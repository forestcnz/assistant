#!/usr/bin/env python3
"""将 GitHub Release 的制品同步到 CNB 镜像 Release。"""

import argparse
import concurrent.futures
import hashlib
import http.client
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

DEFAULT_API_BASE = "https://api.cnb.cool"
DEFAULT_REPOSITORY = "forestcnz/assistant"
DEFAULT_CONCURRENCY = 3
MAX_ATTEMPTS = 4
MIN_UPLOAD_BYTES_PER_SECOND = 200_000
API_TIMEOUT_SECONDS = 60


class CnbError(Exception):
    def __init__(self, message, status=None):
        super().__init__(message)
        self.status = status


def upload_deadline_seconds(size):
    # 跨境上传可能长时间低速拖尾，按最低可接受速率设置总时限。
    return 60 + max(1, (size + MIN_UPLOAD_BYTES_PER_SECOND - 1) // MIN_UPLOAD_BYTES_PER_SECOND)


def sha256_file(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(128 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


class CnbClient:
    def __init__(self, api_base, repository, token):
        self.api_base = api_base.rstrip("/")
        self.repository = repository
        self.token = token

    def request(self, method, path, body=None, allow_404=False):
        url = f"{self.api_base}/{self.repository}{path}"
        data = None
        headers = {
            "Accept": "application/vnd.cnb.api+json",
            "Authorization": f"Bearer {self.token}",
        }
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"
        request = urllib.request.Request(url, data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(request, timeout=API_TIMEOUT_SECONDS) as response:
                text = response.read().decode("utf-8")
        except urllib.error.HTTPError as error:
            if allow_404 and error.code == 404:
                return None
            detail = error.read().decode("utf-8", errors="replace")
            raise CnbError(f"CNB API {method} {path} failed with {error.code}: {detail}",
                           status=error.code) from error
        except (urllib.error.URLError, TimeoutError, OSError) as error:
            raise CnbError(f"CNB API {method} {path} failed: {error}") from error
        if not text.strip():
            return None
        try:
            return json.loads(text)
        except json.JSONDecodeError as error:
            raise CnbError(f"CNB API {method} {path} returned invalid JSON: {error}") from error

    def ensure_release(self, tag, github_release, target_commitish, make_latest):
        encoded_tag = urllib.parse.quote(tag, safe="")
        existing = self.request("GET", f"/-/releases/tags/{encoded_tag}", allow_404=True)
        fields = {
            "name": github_release.get("name") or github_release.get("tagName") or tag,
            "body": github_release.get("body") or "",
            "prerelease": bool(github_release.get("isPrerelease") or github_release.get("prerelease")),
            "make_latest": "true" if make_latest else "false",
        }
        if existing:
            self.request("PATCH", f"/-/releases/{existing['id']}", fields)
            return existing
        payload = dict(fields)
        payload.update({
            "tag_name": tag,
            # 只同步制品：新标签由 CNB 基于已有分支自动创建，不推送源码提交。
            "target_commitish": target_commitish,
            "draft": False,
        })
        return self.request("POST", "/-/releases", payload)

    def upload_asset(self, release_id, path, overwrite):
        name = path.name
        size = path.stat().st_size
        target = self.request("POST", f"/-/releases/{release_id}/asset-upload-url", {
            "asset_name": name,
            "size": size,
            "overwrite": overwrite,
            # 0 表示永久保留，保证历史版本和增量包长期可下载。
            "ttl": 0,
        })
        if not isinstance(target, dict) or not target.get("upload_url") or not target.get("verify_url"):
            raise CnbError(f"CNB did not return upload URLs for {name}")
        self._put_file(target["upload_url"], path)
        self._confirm(target["verify_url"])

    def _put_file(self, upload_url, path):
        parsed = urllib.parse.urlsplit(upload_url)
        if parsed.scheme != "https" or not parsed.hostname:
            raise CnbError(f"Invalid CNB upload URL: {upload_url}")
        size = path.stat().st_size
        deadline_seconds = upload_deadline_seconds(size)
        deadline = time.monotonic() + deadline_seconds
        target = parsed.path + (f"?{parsed.query}" if parsed.query else "")
        connection = http.client.HTTPSConnection(
            parsed.hostname, parsed.port or 443, timeout=max(10, min(60, deadline_seconds)))
        try:
            connection.putrequest("PUT", target)
            connection.putheader("Content-Type", "application/octet-stream")
            connection.putheader("Content-Length", str(size))
            connection.endheaders()
            sent = 0
            with path.open("rb") as stream:
                while sent < size:
                    if time.monotonic() > deadline:
                        raise CnbError(f"Uploading {path.name} exceeded deadline")
                    chunk = stream.read(min(256 * 1024, size - sent))
                    if not chunk:
                        raise CnbError(f"{path.name} ended before reaching the expected size")
                    connection.send(chunk)
                    sent += len(chunk)
            response = connection.getresponse()
            body = response.read().decode("utf-8", errors="replace")
            if response.status not in (200, 201, 204):
                raise CnbError(f"CNB object upload failed with {response.status}: {body}")
        except CnbError:
            raise
        except (OSError, http.client.HTTPException) as error:
            raise CnbError(f"CNB object upload failed: {error}") from error
        finally:
            connection.close()

    def _confirm(self, verify_url):
        # 与 dbx 的同步脚本一致：先解码 verify_url 中的附件路径，再补上永久保留参数。
        decoded = urllib.parse.unquote(verify_url)
        parts = urllib.parse.urlsplit(decoded)
        query = urllib.parse.parse_qsl(parts.query, keep_blank_values=True)
        if not any(key == "ttl" for key, _ in query):
            query.append(("ttl", "0"))
        url = urllib.parse.urlunsplit((
            parts.scheme, parts.netloc, parts.path, urllib.parse.urlencode(query), parts.fragment))
        request = urllib.request.Request(url, data=b"", method="POST", headers={
            "Accept": "application/vnd.cnb.api+json",
            "Authorization": f"Bearer {self.token}",
        })
        try:
            with urllib.request.urlopen(request, timeout=API_TIMEOUT_SECONDS) as response:
                response.read()
        except urllib.error.HTTPError as error:
            detail = error.read().decode("utf-8", errors="replace")
            raise CnbError(f"CNB upload confirmation failed with {error.code}: {detail}",
                           status=error.code) from error
        except (urllib.error.URLError, TimeoutError, OSError) as error:
            raise CnbError(f"CNB upload confirmation failed: {error}") from error

    def delete_asset(self, release_id, asset_id):
        self.request("DELETE", f"/-/releases/{release_id}/assets/{asset_id}")


def invoke_retry(action, what):
    for attempt in range(1, MAX_ATTEMPTS + 1):
        try:
            return action()
        except CnbError as error:
            status = error.status
            retryable = status is None or status == 429 or status >= 500
            if attempt == MAX_ATTEMPTS or not retryable:
                raise
            delay = 2 ** (attempt - 1) * 5
            print(f"{what} failed ({error}); retrying in {delay}s", file=sys.stderr)
            time.sleep(delay)


def upload_with_retry(client, release_id, path, overwrite):
    for attempt in range(1, MAX_ATTEMPTS + 1):
        try:
            print(f"Uploading {path.name} (attempt {attempt}/{MAX_ATTEMPTS})...")
            client.upload_asset(release_id, path, overwrite)
            print(f"Uploaded {path.name}.")
            return
        except CnbError as error:
            if attempt == MAX_ATTEMPTS or error.status in (400, 401, 404):
                raise
            delay = 2 ** (attempt - 1) * 5
            print(f"Upload failed for {path.name}: {error}; retrying in {delay}s", file=sys.stderr)
            time.sleep(delay)


def parse_args():
    parser = argparse.ArgumentParser(description="Sync GitHub release assets to CNB")
    parser.add_argument("--github-release", required=True, help="gh release view JSON file")
    parser.add_argument("--assets-dir", required=True, help="Directory containing release assets")
    parser.add_argument("--target-commitish", default="main",
                        help="Existing CNB branch used when creating a missing release tag")
    parser.add_argument("--overwrite-existing", action="store_true")
    parser.add_argument("--prune-assets", action="store_true")
    parser.add_argument("--make-latest", action="store_true")
    parser.add_argument("--api-base", default=os.environ.get("CNB_API_BASE", DEFAULT_API_BASE))
    parser.add_argument("--repository",
                        default=os.environ.get("CNB_REPOSITORY", DEFAULT_REPOSITORY))
    parser.add_argument("--concurrency", type=int,
                        default=int(os.environ.get("CNB_UPLOAD_CONCURRENCY",
                                                   DEFAULT_CONCURRENCY)))
    return parser.parse_args()


def main():
    args = parse_args()
    token = os.environ.get("CNB_TOKEN", "")
    if not token:
        raise SystemExit("CNB_TOKEN is required.")
    if args.concurrency < 1:
        raise SystemExit("CNB_UPLOAD_CONCURRENCY must be a positive integer.")

    github_release = json.loads(Path(args.github_release).read_text(encoding="utf-8"))
    tag = github_release.get("tagName") or github_release.get("tag_name")
    if not tag:
        raise SystemExit("GitHub release JSON is missing tagName.")

    assets_dir = Path(args.assets_dir)
    assets = sorted((path for path in assets_dir.iterdir() if path.is_file()),
                    key=lambda path: (-path.stat().st_size, path.name))
    if not assets:
        raise SystemExit(f"No release assets found in {assets_dir}.")

    client = CnbClient(args.api_base, args.repository, token)
    release = invoke_retry(
        lambda: client.ensure_release(tag, github_release, args.target_commitish, args.make_latest),
        "Ensuring CNB release")
    release_id = release.get("id") if isinstance(release, dict) else None
    if not release_id:
        raise SystemExit("CNB release response is missing id.")

    existing_names = {asset.get("name") for asset in (release.get("assets") or [])}
    to_upload = [path for path in assets
                 if args.overwrite_existing or path.name not in existing_names]
    print(f"Uploading {len(to_upload)} CNB asset(s) with concurrency {args.concurrency}.")
    if to_upload:
        with concurrent.futures.ThreadPoolExecutor(max_workers=args.concurrency) as executor:
            futures = [executor.submit(upload_with_retry, client, release_id, path,
                                       args.overwrite_existing)
                       for path in to_upload]
            for future in futures:
                future.result()

    encoded_tag = urllib.parse.quote(tag, safe="")
    release = invoke_retry(
        lambda: client.request("GET", f"/-/releases/tags/{encoded_tag}"),
        "Refreshing CNB release")
    remote_assets = release.get("assets") or []
    remote_by_name = {asset.get("name"): asset for asset in remote_assets}
    for path in assets:
        asset = remote_by_name.get(path.name)
        expected = sha256_file(path)
        if not asset or asset.get("hash_value") != expected:
            actual = asset.get("hash_value") if asset else "missing"
            raise SystemExit(f"CNB asset {path.name} has hash {actual}, expected {expected}.")

    if args.prune_assets:
        expected_names = {path.name for path in assets}
        for asset in remote_assets:
            name = asset.get("name")
            if name in expected_names:
                continue
            asset_id = asset.get("id")
            if not asset_id:
                raise SystemExit(f"CNB asset {name} is missing its id.")
            invoke_retry(lambda: client.delete_asset(release_id, asset_id),
                         f"Deleting stale CNB asset {name}")
            print(f"Deleted stale CNB asset: {name}")

    print(f"Synced CNB release {tag} ({len(assets)} asset(s)).")


if __name__ == "__main__":
    main()
