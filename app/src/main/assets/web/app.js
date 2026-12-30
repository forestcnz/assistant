(() => {
  const dom = {
    taskList: document.getElementById("task-list"),
    exportAll: document.getElementById("export-all-tasks"),
    orderHint: document.getElementById("task-order-hint"),
    search: document.getElementById("task-search"),
    tasksPage: document.getElementById("tasks-page"),
    groupsPage: document.getElementById("groups-page"),
    templatesPage: document.getElementById("templates-page"),
    marketHistoryPage: document.getElementById("market-history-page"),
    templateRail: document.getElementById("template-rail"),
    templateList: document.getElementById("template-list"),
    templateSearch: document.getElementById("template-search"),
    templateEmpty: document.getElementById("empty-template-editor"),
    templateEditorHost: document.getElementById("template-editor-host"),
    taskEditorHost: document.getElementById("task-editor-host"),
    workspaceNav: document.getElementById("workspace-nav"),
    groupList: document.getElementById("groups-list"),
    groupSearch: document.getElementById("group-search"),
    groupDetail: document.getElementById("group-detail"),
    groupMembers: null,
    groupSources: null,
    taskRail: document.getElementById("task-rail"),
    empty: document.getElementById("empty-editor"),
    editor: document.getElementById("editor"),
    content: document.getElementById("editor-content"),
    taskName: document.getElementById("current-task-name"),
    editorContext: document.getElementById("editor-context"),
    exitTemplate: document.getElementById("exit-template"),
    saveState: document.getElementById("save-state"),
    meta: document.getElementById("task-meta"),
    modal: document.getElementById("modal-layer"),
    toast: document.getElementById("toast"),
    imageInput: document.getElementById("image-file-input"),
    assetInput: document.getElementById("asset-file-input"),
    saveButton: document.getElementById("save-task"),
    previewButton: document.getElementById("preview-code"),
    publishButton: document.getElementById("publish-task"),
    serverState: document.getElementById("server-state")
  };

  const catalog = {
    common: [
      ["click", "点击", "坐标操作"],
      ["swipe", "滑动", "起点与终点"],
      ["gesture", "轨迹手势", "按轨迹点滑动"],
      ["repeatClick", "连续点击", "同一位置点多次"],
      ["wait", "等待", "设置停留时间"],
      ["log", "记录日志", "输出运行信息"],
      ["toastLog", "弹窗提示", "屏幕显示短提示"]
    ],
    control: [
      ["sequence", "顺序组", "整组按序执行"],
      ["repeat:count", "固定循环", "重复指定次数"],
      ["repeat:while", "条件循环", "条件成立时执行"],
      ["repeat:until", "直到满足", "满足条件后退出"],
      ["repeat:forever", "持续循环", "直到跳出或停止"],
      ["condition", "条件分支", "如果 / 否则"],
      ["imageSwitch", "图片分支", "按命中的图片分支"],
      ["anchor", "锚点", "跳转目标标记"],
      ["onError", "异常兜底", "出错时执行"],
      ["break", "退出循环", "跳出最近一层"],
      ["continue", "进入下一轮", "跳过本轮余下步骤"],
      ["endRound", "结束本轮", "完成当前整任务轮次"],
      ["pause", "暂停运行", "等待手动继续"],
      ["stop", "停止运行", "终止后续任务"]
    ],
    screen: [
      ["image", "找图", "匹配图片，返回位置"],
      ["imageNearCenter", "找图（近中心）", "多个命中取最靠近屏幕中心"],
      ["imageStreak", "连续找图", "按间隔连续多次均看到图片才算命中"],
      ["waitClick", "等图点击", "图片出现后点击"],
      ["text", "找字", "匹配文字，返回位置"],
      ["waitCondition", "等待条件成立", "条件满足后继续"],
      ["waitImageAppear", "等待图片出现", "图片出现后继续"],
      ["waitImageGone", "等待图片消失", "图片消失后继续"],
      ["waitImageAppearGone", "等图出现再消失", "先在限时内等图片出现，出现后再等它消失"],
      ["waitStable", "等待界面稳定", "画面停止变化后继续"],
      ["multiImage", "多图匹配", "任一或全部命中"],
      ["dialogClear", "弹窗清理", "循环点掉一组弹窗"],
      ["waitEvent", "长等待", "固定时长或等图"]
    ]
  };
  const catalogFlat = Object.values(catalog).flat();
  const categoryNames = { common: "常用动作", control: "流程控制", screen: "屏幕识别" };
  const convertibleImageTypes = [
    "image", "imageNearCenter", "imageStreak", "waitClick",
    "waitImageAppear", "waitImageGone", "waitImageAppearGone", "multiImage"
  ];
  const convertibleImagePropKeys = [
    "asset", "images", "matchMode", "threshold", "region", "timeout", "poll",
    "count", "intervalSec", "timeoutSec", "appearTimeoutSec", "goneTimeoutSec",
    "onMatch", "offsetX", "offsetY", "duration", "stable", "afterWait",
    "clickRetry", "missLimit", "retries", "retryGap",
    "onMiss", "onTimeout", "onAppearTimeout", "onGoneTimeout", "failure"
  ];
  function isConvertibleImageType(type) {
    return convertibleImageTypes.includes(type);
  }

  let tasks = [];
  let groups = [];
  let activeGroupId = "";
  let groupTaskQuery = "";
  let current = null;
  let mode = "script";
  const dirtyModes = new Set();
  let busy = false;
  let assets = null;
  let assetsError = "";
  let assetView = "current";
  let imageHistory = null;
  let historyError = "";
  let assetRevision = 0;
  let flow = null;
  let selectedId = null;
  let category = "common";
  let libraryView = "modules";
  let templates = [];
  let templatesError = "";
  let snippets = [];
  let snippetsError = "";
  let templateReturnState = null;
  let insertTarget = { parentId: null, slot: "children", index: Number.MAX_SAFE_INTEGER };
  const expanded = new Set();
  const canvasView = { x: 0, y: 32, zoom: 1 };
  const groupCanvasViews = new Map();
  let exportingTasks = false;
  let taskOrderRevision = 0;
  let canvasPanKey = false;
  let drag = null;
  let suppressNextClick = false;
  let pendingImageNode = null;
  let toastTimer = null;
  let nextNodeId = 0;
  let flowUndoStack = [];
  let flowRedoStack = [];
  let flowBaseline = "";

  function esc(value) {
    return String(value ?? "").replace(/[&<>"']/g, c => ({
      "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"
    })[c]);
  }

  function uid() {
    return `node-${Date.now().toString(36)}-${(++nextNodeId).toString(36)}-${Math.random().toString(36).slice(2, 7)}`;
  }

  function toast(message, error = false) {
    clearTimeout(toastTimer);
    dom.toast.textContent = message;
    dom.toast.className = `toast show${error ? " error" : ""}`;
    toastTimer = setTimeout(() => dom.toast.className = "toast", 2600);
  }

  async function api(path, options = {}) {
    const headers = new Headers(options.headers || {});
    if (current?.templateId && options.method && options.method !== "GET" &&
        path.startsWith(`/api/flow-templates/${encodeURIComponent(current.templateId)}/`) && !headers.has("If-Match")) {
      headers.set("If-Match", String(current.revision));
    }
    if (options.body && !headers.has("Content-Type")) headers.set("Content-Type", "application/json; charset=UTF-8");
    const response = await fetch(path, { ...options, headers });
    const text = await response.text();
    let data = null;
    try { data = text ? JSON.parse(text) : {}; } catch { data = { source: text }; }
    if (!response.ok) {
      const error = new Error(data.error || `请求失败 (${response.status})`);
      error.status = response.status;
      throw error;
    }
    const revision = response.headers.get("X-Template-Revision");
    if (revision && current?.templateId && path.startsWith(`/api/flow-templates/${encodeURIComponent(current.templateId)}/`)) {
      current.revision = Number(revision);
    }
    return data;
  }

  function setDirty(value) {
    if (value) dirtyModes.add(mode);
    else dirtyModes.delete(mode);
    updateSaveState();
  }

  function updateSaveState() {
    const dirty = dirtyModes.size > 0;
    dom.saveState.textContent = dirty ? "有未保存修改" : "已保存";
    dom.saveState.style.color = dirty ? "var(--orange-dark)" : "var(--muted)";
    dom.saveButton.disabled = !dirtyModes.has(mode);
  }

  function serializedFlow() {
    return flow ? JSON.stringify(flow) : "";
  }

  function resetFlowHistory() {
    flowUndoStack = [];
    flowRedoStack = [];
    flowBaseline = serializedFlow();
  }

  function markFlowSaved() {
    flowBaseline = serializedFlow();
  }

  function isTextEditingTarget(target) {
    return target instanceof HTMLElement &&
      (target.isContentEditable || Boolean(target.closest("input, textarea, select, [contenteditable='true']")));
  }

  function captureFlowSnapshot() {
    return {
      flow: serializedFlow(),
      selectedId,
      insertTarget: { ...insertTarget },
      expanded: [...expanded]
    };
  }

  function pushFlowUndoSnapshot() {
    if (!flow) return;
    flowRedoStack = [];
    const snapshot = captureFlowSnapshot();
    if (flowUndoStack.at(-1)?.flow === snapshot.flow) return;
    flowUndoStack.push(snapshot);
    if (flowUndoStack.length > 100) flowUndoStack.shift();
  }

  function restoreFlowSnapshot(snapshot) {
    flow = JSON.parse(snapshot.flow);
    selectedId = snapshot.selectedId;
    insertTarget = { ...snapshot.insertTarget };
    expanded.clear();
    snapshot.expanded.forEach(id => expanded.add(id));
    pendingImageNode = null;
    setDirty(serializedFlow() !== flowBaseline);
    renderFlowEditor();
  }

  function undoFlowEdit() {
    const snapshot = flowUndoStack.pop();
    if (!snapshot) return false;
    flowRedoStack.push(captureFlowSnapshot());
    restoreFlowSnapshot(snapshot);
    toast("已撤销上一步");
    return true;
  }

  function redoFlowEdit() {
    const snapshot = flowRedoStack.pop();
    if (!snapshot) return false;
    flowUndoStack.push(captureFlowSnapshot());
    if (flowUndoStack.length > 100) flowUndoStack.shift();
    restoreFlowSnapshot(snapshot);
    toast("已重做上一步");
    return true;
  }

  function confirmDiscard() {
    return !dirtyModes.size || confirm("当前修改尚未保存，确定离开吗？");
  }

  function taskPath(name) {
    if (name === undefined && current?.templateId) return `/api/flow-templates/${encodeURIComponent(current.templateId)}`;
    return `/api/tasks/${encodeURIComponent(name ?? current.name)}`;
  }

  async function perform(action) {
    if (busy) return;
    busy = true;
    dom.editor.inert = dom.taskRail.inert = dom.empty.inert = dom.modal.inert = dom.groupsPage.inert = dom.templatesPage.inert = dom.workspaceNav.inert = true;
    try {
      await action();
    } catch (error) {
      toast(error.message, true);
    } finally {
      busy = false;
      dom.editor.inert = dom.taskRail.inert = dom.empty.inert = dom.modal.inert = dom.groupsPage.inert = dom.templatesPage.inert = dom.workspaceNav.inert = false;
    }
  }

  async function loadTasks() {
    try {
      const data = await api("/api/tasks");
      tasks = data.tasks || [];
      taskOrderRevision = Number(data.orderRevision) || 0;
      groups = data.groups || [];
      if (data.templates) templates = data.templates;
      if (data.snippets) snippets = data.snippets;
      if (!groups.some(group => group.id === activeGroupId)) activeGroupId = groups[0]?.id || "";
      renderTaskList();
      renderGroupsPage();
      renderTemplateList();
      dom.serverState.classList.add("online");
      dom.serverState.innerHTML = '<span class="state-dot"></span><span>局域网已连接</span>';
    } catch (error) {
      dom.serverState.innerHTML = '<span class="state-dot"></span><span>连接失败</span>';
      toast(error.message, true);
    }
  }

  const descriptionObserver = new ResizeObserver(entries => {
    for (const { target } of entries) {
      const distance = Math.max(0, target.firstElementChild.scrollWidth - target.clientWidth);
      target.style.setProperty("--desc-distance", `-${distance}px`);
      target.style.setProperty("--desc-duration", `${Math.max(6, distance / 20 + 4)}s`);
      target.classList.toggle("overflowing", distance > 1);
    }
  });

  function renderTaskList() {
    dom.exportAll.disabled = exportingTasks || !tasks.length;
    descriptionObserver.disconnect();
    const query = dom.search.value.trim().toLowerCase();
    // 搜索过滤时隐藏把手：仅在完整列表下支持拖拽排序，避免只保存部分顺序。
    const orderable = !query && tasks.length > 1;
    dom.orderHint.hidden = !orderable;
    const filtered = tasks.filter(task =>
      !query || task.name.toLowerCase().includes(query) || (task.description || "").toLowerCase().includes(query)
    );
    if (!filtered.length) {
      dom.taskList.innerHTML = `<div class="inspector-empty">${query ? "没有匹配的任务" : "暂无任务"}</div>`;
      return;
    }
    dom.taskList.innerHTML = filtered.map(task => `
      <button class="task-item${current?.name === task.name ? " active" : ""}" data-task="${esc(task.name)}"
        ${orderable ? `data-task-row="${esc(task.name)}" title="拖动排序，也可用 ↑ / ↓ 移动"` : ""}>
        <span class="task-line">
          <span class="task-name">${esc(task.name)}</span>
          <span class="task-badge ${task.type}">${task.type === "flow" ? "流程" : "脚本"}</span>
        </span>
        <span class="task-desc" title="${esc(task.description)}"><span>${esc(task.description || (task.imageCount ? `${task.imageCount} 个素材` : "任务目录"))}</span></span>
      </button>
    `).join("");
    dom.taskList.querySelectorAll(".task-desc").forEach(desc => descriptionObserver.observe(desc));
  }

  function renderGroupsPage() {
    const group = groups.find(item => item.id === activeGroupId);
    const query = dom.groupSearch.value.trim().toLowerCase();
    const filtered = groups.filter(item => item.name.toLowerCase().includes(query));
    dom.groupList.innerHTML = filtered.length ? filtered.map(item => `
      <button class="group-item${item.id === activeGroupId ? " active" : ""}" data-group-id="${esc(item.id)}" ${item.id === activeGroupId ? 'aria-current="true"' : ""}>
        <span class="group-item-name">${esc(item.name)}</span><span class="group-item-count">${item.taskNames.length} 个任务</span>
      </button>`).join("") : `<p class="panel-sub">${query ? "没有匹配的分组" : "还没有分组"}</p>`;
    dom.groupMembers = null;
    dom.groupSources = null;
    if (!group) {
      dom.groupDetail.innerHTML = `<div class="group-empty"><div class="empty-symbol">☷</div>
        <h2>创建第一个任务分组</h2><p>将需要一起执行的任务加入分组，设置顺序后即可在悬浮窗中选择执行。</p>
        <button class="primary-button" data-create-group>新建分组</button></div>`;
      return;
    }
    const taskByName = new Map(tasks.map(task => [task.name, task]));
    const members = group.taskNames.map(name => taskByName.get(name)).filter(Boolean);
    dom.groupDetail.innerHTML = `
      <div class="group-detail-head"><div><p class="eyebrow">雕雕助手 / 编辑分组</p><h2>${esc(group.name)}</h2></div>
        <button class="secondary-button" id="refresh-groups">刷新</button></div>
      <nav class="tabs" aria-label="分组功能"><span class="tab active">组内任务</span><button class="tab" id="edit-group">分组设置</button><span class="tab-spacer"></span><span class="meta">${members.length} 个任务 · 自动保存</span></nav>
      <div class="group-editor-body"><section class="flow-canvas group-canvas" data-group-canvas="${esc(group.id)}" tabindex="0" aria-label="组内任务画布">
      <div class="canvas-stage">
      <div class="boundary"><span class="boundary-dot"></span><span>开始</span><span class="boundary-line"></span><span>从上到下执行</span></div>
      <div class="group-members" id="group-members">${members.length ? members.map((task, index) => `
        <div class="task-entry" data-task-entry="${esc(task.name)}" tabindex="0" title="拖动排序，也可用 ↑ / ↓ 移动">
          <div class="group-member-info"><p class="group-member-name">${esc(task.name)}</p>${task.description ? `<p class="group-member-desc">${esc(task.description)}</p>` : ""}</div>
          <button class="icon-button group-remove" data-remove-group-task="${esc(task.name)}" title="移出当前分组" aria-label="将 ${esc(task.name)} 移出当前分组">×</button>
        </div>`).join("") : '<div class="group-empty"><div class="empty-symbol">＋</div><h2>拖拽任务到这里</h2><p>从任务列表拖入任务，或点击任务旁的＋加入当前分组。</p></div>'}</div>
      <div class="boundary end"><span class="boundary-dot"></span><span>分组完成</span><span class="boundary-line"></span></div></div>
      <div class="canvas-hint" aria-hidden="true">拖动空白平移 · Ctrl / ⌘ + 滚轮缩放</div>
      <div class="canvas-controls" data-canvas-controls role="group" aria-label="分组画布操作">
        <button data-canvas-action="out" title="缩小" aria-label="缩小">−</button><span class="canvas-zoom">100%</span>
        <button data-canvas-action="in" title="放大" aria-label="放大">＋</button>
        <button data-canvas-action="fit" title="适应画布">适应</button><button data-canvas-action="reset" title="回到分组起点并恢复 100%">起点</button>
      </div></section>
        <aside class="group-task-library" aria-label="可添加的任务"><h3 class="panel-title">任务列表</h3><p class="panel-sub">拖入执行顺序或左侧分组。同一任务可加入多个分组。</p>
          <label class="search"><span>⌕</span><input id="group-task-search" type="search" placeholder="搜索任务" value="${esc(groupTaskQuery)}"></label>
          <div class="group-task-sources" id="group-task-sources"></div>
        </aside></div>`;
    dom.groupMembers = document.getElementById("group-members");
    dom.groupSources = document.getElementById("group-task-sources");
    const canvas = dom.groupDetail.querySelector(".group-canvas");
    bindCanvas(canvas);
    applyCanvasView(canvas);
    renderGroupTaskSources();
  }

  async function exportAllTasks() {
    if (exportingTasks || !tasks.length) return;
    exportingTasks = true;
    dom.exportAll.disabled = true;
    dom.exportAll.textContent = "正在导出…";
    try {
      const response = await fetch("/api/task-bundle");
      if (!response.ok) {
        const result = await response.json();
        throw new Error(result.error || "导出失败");
      }
      const blob = await response.blob();
      const encoded = response.headers.get("Content-Disposition")?.match(/filename\*=UTF-8''([^;]+)/i)?.[1];
      const filename = encoded ? decodeURIComponent(encoded) : "全部任务.zip";
      const url = URL.createObjectURL(blob);
      const link = document.createElement("a");
      link.href = url;
      link.download = filename;
      document.body.appendChild(link);
      link.click();
      link.remove();
      setTimeout(() => URL.revokeObjectURL(url), 60000);
      toast("已导出手机端保存的全部任务与分组");
    } catch (error) {
      toast(error.message || "导出失败", true);
    } finally {
      exportingTasks = false;
      dom.exportAll.textContent = "全部导出";
      dom.exportAll.disabled = !tasks.length;
    }
  }

  function renderGroupTaskSources() {
    if (!dom.groupSources) return;
    const group = groups.find(item => item.id === activeGroupId);
    const members = new Set(group?.taskNames || []);
    const query = groupTaskQuery.trim().toLowerCase();
    const filtered = tasks.filter(task => task.name.toLowerCase().includes(query) || (task.description || "").toLowerCase().includes(query));
    dom.groupSources.innerHTML = filtered.length ? filtered.map(task => `
      <div class="group-source-task" data-group-task-source="${esc(task.name)}" tabindex="0" title="拖入分组">
        <div class="group-member-info"><p class="group-member-name">${esc(task.name)}</p><p class="group-member-desc">${members.has(task.name) ? "已在当前分组" : task.type === "flow" ? "流程任务" : "脚本任务"}</p></div>
        <button class="icon-button" data-add-group-task="${esc(task.name)}" ${members.has(task.name) ? "disabled" : ""} title="加入当前分组" aria-label="将 ${esc(task.name)} 加入当前分组">${members.has(task.name) ? "✓" : "＋"}</button>
      </div>`).join("") : `<div class="inspector-empty">${query ? "没有匹配的任务" : "请先在任务管理中创建任务"}</div>`;
  }

  function showPage() {
    const requested = location.hash.slice(1);
    const page = ["groups", "templates", "market-history"].includes(requested) ? requested : "tasks";
    if (page !== "templates" && current?.templateId) {
      if (!confirmDiscard()) {
        history.replaceState(null, "", "#templates");
        return;
      }
      restoreTaskEditor();
    }
    dom.tasksPage.hidden = page !== "tasks";
    dom.groupsPage.hidden = page !== "groups";
    dom.templatesPage.hidden = page !== "templates";
    dom.marketHistoryPage.hidden = page !== "market-history";
    marketHistory.setVisible(page === "market-history");
    dom.workspaceNav.querySelectorAll("[data-page]").forEach(link => {
      if (link.dataset.page === page) link.setAttribute("aria-current", "page");
      else link.removeAttribute("aria-current");
    });
    dom.taskRail.classList.remove("open");
    dom.templateRail.classList.remove("open");
    if (page === "groups") renderGroupsPage();
    if (page === "templates") renderTemplateList();
  }

  function groupModal(group = null) {
    showModal(`
      <div class="modal-head">
        <div><h3>${group ? "分组设置" : "新建分组"}</h3><p>${group ? esc(group.name) : "创建后可在详情页拖拽添加任务"}</p></div>
        <button class="modal-close" data-close-modal aria-label="关闭">×</button>
      </div>
      <form id="group-form">
        <div class="modal-body settings-body">
          <label class="field"><span>分组名称</span><input class="input" name="name" required maxlength="50" value="${esc(group?.name || "")}" placeholder="例如：每日任务"></label>
        </div>
        <div class="modal-actions settings-actions">
          ${group ? '<button class="secondary-button danger" type="button" id="delete-group">删除分组</button>' : ""}
          <button class="secondary-button" type="button" data-close-modal>取消</button><button class="primary-button" type="submit">${group ? "保存设置" : "创建"}</button>
        </div>
      </form>`);
    const form = dom.modal.querySelector("form");
    form.onsubmit = event => {
      event.preventDefault();
      const name = form.elements.namedItem("name").value.trim();
      if (!name) return toast("请输入分组名称", true);
      const taskNames = group?.taskNames || [];
      perform(async () => {
        try {
          const result = await api(group ? `/api/task-groups/${encodeURIComponent(group.id)}` : "/api/task-groups", {
            method: group ? "PUT" : "POST",
            headers: group ? { "If-Match": String(group.revision) } : {},
            body: JSON.stringify({ name, taskNames })
          });
          activeGroupId = result.group.id;
          dom.groupSearch.value = "";
          closeModal();
          await loadTasks();
          toast(group ? "分组设置已保存" : "分组已创建，可拖拽添加任务");
        } catch (error) {
          await loadTasks();
          if (group && [404, 409].includes(error.status)) {
            const latest = groups.find(item => item.id === group.id);
            if (latest) groupModal(latest);
            else closeModal();
          }
          throw error;
        }
      });
    };
    if (group) form.querySelector("#delete-group").onclick = () => {
      if (!confirm(`删除分组「${group.name}」？组内任务会保留。`)) return;
      perform(async () => {
        try {
          await api(`/api/task-groups/${encodeURIComponent(group.id)}`, { method: "DELETE", headers: { "If-Match": String(group.revision) } });
          activeGroupId = "";
          closeModal();
          await loadTasks();
          toast("分组已删除，任务已保留");
        } catch (error) {
          await loadTasks();
          throw error;
        }
      });
    };
    form.elements.namedItem("name").focus();
  }

  /** 保存任务列表顺序；版本不一致时服务端返回 409，刷新后由用户重试。 */
  async function saveTaskOrder(names, focusName = null) {
    const before = tasks.map(task => task.name);
    if (names.length !== before.length || names.every((name, index) => name === before[index])) {
      renderTaskList();
      return;
    }
    await perform(async () => {
      try {
        const result = await api("/api/tasks/order", {
          method: "PUT", headers: { "If-Match": String(taskOrderRevision) },
          body: JSON.stringify({ taskNames: names })
        });
        taskOrderRevision = Number(result.revision) || taskOrderRevision;
        const byName = new Map(tasks.map(task => [task.name, task]));
        tasks = names.map(name => byName.get(name)).filter(Boolean);
        renderTaskList();
        if (dom.groupSources) renderGroupTaskSources();
        toast("任务顺序已保存");
      } catch (error) {
        await loadTasks();
        throw error;
      }
    });
    // perform 期间任务栏是 inert 状态，结束后再恢复键盘焦点。
    if (focusName) {
      const handle = [...dom.taskList.querySelectorAll("[data-task-row]")]
        .find(item => item.dataset.taskRow === focusName);
      handle?.focus({ preventScroll: true });
    }
  }

  async function moveGroupTask(groupId, name, targetName, after) {
    const group = groups.find(item => item.id === groupId);
    if (!group || name === targetName || !group.taskNames.includes(name) || !group.taskNames.includes(targetName)) return;
    const taskNames = group.taskNames.filter(item => item !== name);
    taskNames.splice(taskNames.indexOf(targetName) + (after ? 1 : 0), 0, name);
    if (taskNames.every((item, index) => item === group.taskNames[index])) return;
    await updateGroupMembers(group, taskNames, "分组顺序已保存", name);
  }

  async function addGroupTask(groupId, name, targetName = null, after = true) {
    const group = groups.find(item => item.id === groupId);
    if (!group || !tasks.some(task => task.name === name)) return;
    if (group.taskNames.includes(name)) return toast("该任务已在此分组中");
    const taskNames = [...group.taskNames];
    const index = targetName == null ? -1 : taskNames.indexOf(targetName);
    taskNames.splice(index < 0 ? taskNames.length : index + (after ? 1 : 0), 0, name);
    await updateGroupMembers(group, taskNames, "任务已加入分组", name);
  }

  async function removeGroupTask(name) {
    const group = groups.find(item => item.id === activeGroupId);
    if (!group || !group.taskNames.includes(name)) return;
    await updateGroupMembers(group, group.taskNames.filter(item => item !== name), "已移出当前分组");
  }

  async function updateGroupMembers(group, taskNames, message, focusName = null) {
    await perform(async () => {
      try {
        const result = await api(`/api/task-groups/${encodeURIComponent(group.id)}`, {
          method: "PUT", headers: { "If-Match": String(group.revision) },
          body: JSON.stringify({ name: group.name, taskNames })
        });
        groups = groups.map(item => item.id === result.group.id ? result.group : item);
        const sourceScrollTop = dom.groupSources?.scrollTop || 0;
        activeGroupId = group.id;
        renderGroupsPage();
        dom.groupSources.scrollTop = sourceScrollTop;
        if (focusName) {
          const handle = [...dom.groupMembers.querySelectorAll("[data-task-entry]")].find(handle => handle.dataset.taskEntry === focusName);
          handle?.focus({ preventScroll: true });
          if (handle) revealCanvasElement(handle.closest(".group-canvas"), handle.closest(".task-entry"));
        }
        toast(message);
      } catch (error) {
        await loadTasks();
        throw error;
      }
    });
  }

  async function openTask(name) {
    if (busy) return;
    if (templateReturnState) {
      if (!confirmDiscard()) return;
      restoreTaskEditor();
    }
    if (current?.name === name) return dom.taskRail.classList.remove("open");
    if (!confirmDiscard()) return;
    await perform(async () => {
      const data = await api(taskPath(name));
      const nextFlow = data.type === "flow" ? JSON.parse(data.source) : null;
      current = data;
      mode = data.type === "flow" ? "flow" : "script";
      flow = nextFlow;
      resetFlowHistory();
      assets = null;
      assetsError = "";
      assetView = "current";
      imageHistory = null;
      historyError = "";
      assetRevision = 0;
      Object.assign(canvasView, { x: 0, y: 32, zoom: 1 });
      selectedId = null;
      expanded.clear();
      (flow?.nodes || []).forEach(node => expanded.add(node.id));
      insertTarget = { parentId: null, slot: "children", index: Number.MAX_SAFE_INTEGER };
      dirtyModes.clear();
      dom.empty.hidden = true;
      dom.editor.hidden = false;
      dom.taskRail.classList.remove("open");
      renderEditor();
      renderTaskList();
    });
  }

  function renderEditor() {
    dom.taskName.textContent = current.name;
    dom.editorContext.textContent = current.templateId ? "雕雕助手 / 编辑常用模板" : "雕雕助手 / 编辑任务";
    dom.exitTemplate.hidden = !current.templateId;
    dom.publishButton.hidden = Boolean(current.templateId);
    dom.saveButton.textContent = current.templateId ? "保存模板" : "保存";
    document.getElementById("task-settings").textContent = current.templateId ? "模板设置" : "任务设置";
    const loop = current.loopMode === "duration" ? `${current.durationSec} 秒`
      : current.loopMode === "untilStopped" ? "直到手动停止" : `${current.globalCount} 次`;
    dom.meta.textContent = current.templateId ? "共享模板 · 独立保存" : `${current.type === "flow" ? "可视化流程" : "JavaScript"} · ${loop}`;
    dom.saveButton.hidden = dom.previewButton.hidden = mode === "assets";
    updateSaveState();
    dom.editor.querySelectorAll(".tab").forEach(tab => {
      tab.hidden = (tab.dataset.mode === "flow" && current?.type !== "flow") ||
        (current.templateId && tab.dataset.mode === "script");
      tab.classList.toggle("active", tab.dataset.mode === mode);
    });
    if (mode === "script") renderScriptEditor();
    else if (mode === "flow") renderFlowEditor();
    else renderAssets();
  }

  function renderScriptEditor() {
    const editedFromFlow = current.type === "flow";
    if (current.editorSource == null) current.editorSource = current.scriptSource ?? current.source;
    dom.content.innerHTML = `
      <div class="script-workspace">
        <div class="code-frame">
          <div class="code-head"><span class="code-dot"></span><strong>task.js</strong><span>JAVASCRIPT</span></div>
          <textarea class="script-editor" id="script-editor" spellcheck="false">${esc(current.editorSource)}</textarea>
        </div>
        <div class="script-hint">${editedFromFlow
          ? "当前显示流程生成的 task.js。修改并保存后，任务会转换为普通脚本任务。"
          : "支持 Ctrl / Command + S 保存。脚本将直接写入当前任务的 task.js。"}</div>
      </div>`;
    const editor = document.getElementById("script-editor");
    editor.addEventListener("input", () => {
      current.editorSource = editor.value;
      setDirty(true);
    });
    editor.addEventListener("keydown", event => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "s") {
        event.preventDefault();
        saveCurrent();
      }
      if (event.key === "Tab") {
        event.preventDefault();
        const start = editor.selectionStart;
        editor.setRangeText("  ", start, editor.selectionEnd, "end");
        current.editorSource = editor.value;
        setDirty(true);
      }
    });
  }

  function newNode(def) {
    const [typeValue, forcedMode] = def[0].split(":");
    const type = typeValue;
    const node = {
      id: uid(),
      type,
      title: def[1],
      enabled: true,
      props: { failure: "skip" }
    };
    if (type === "click") Object.assign(node.props, { x: 960, y: 540, duration: 50 });
    if (type === "swipe") Object.assign(node.props, { x: 960, y: 800, endX: 960, endY: 300, duration: 300 });
    if (type === "gesture") Object.assign(node.props, { points: [[960, 800], [960, 300]], duration: 300 });
    if (type === "wait") node.props.duration = 1000;
    if (type === "log") Object.assign(node.props, { text: "流程运行完成", level: "info" });
    if (type === "toastLog") node.props.text = "流程运行完成";
    if (type === "repeat") {
      Object.assign(node.props, { mode: forcedMode || "count", count: 5, interval: 300 });
      node.children = [];
    }
    if (type === "sequence") node.children = [];
    if (type === "condition") {
      Object.assign(node.props, {
        conditionKind: "image", conditionValue: "", combine: "single", click: false,
        offsetX: 0, offsetY: 0
      });
      node.then = [];
      node.else = [];
    }
    if (type === "image" || type === "imageNearCenter") {
      Object.assign(node.props, {
        asset: "", threshold: 0.9, timeout: 5000, poll: 300,
        onMatch: "recognize", onMiss: "continue", region: "",
        offsetX: 0, offsetY: 0
      });
    }
    if (type === "imageStreak") {
      Object.assign(node.props, {
        asset: "", threshold: 0.9, region: "",
        count: 3, intervalSec: 1, timeoutSec: 10,
        onMatch: "recognize", onMiss: "continue",
        offsetX: 0, offsetY: 0
      });
    }
    if (type === "text") {
      Object.assign(node.props, {
        text: "", match: "contains", timeout: 5000, poll: 300,
        onMatch: "recognize", onMiss: "continue", region: ""
      });
    }
    if (type === "waitCondition") {
      Object.assign(node.props, {
        conditionKind: "image", conditionValue: "", combine: "single",
        timeout: 10000, poll: 300, onTimeout: "skip"
      });
    }
    if (type === "waitImageAppear" || type === "waitImageGone") {
      Object.assign(node.props, {
        asset: "", threshold: 0.9, timeout: 10000, poll: 300,
        region: "", onTimeout: "skip"
      });
    }
    if (type === "waitImageAppearGone") {
      Object.assign(node.props, {
        asset: "", threshold: 0.9, region: "",
        appearTimeoutSec: 5, goneTimeoutSec: 30,
        poll: 300,
        onAppearTimeout: "skip", onGoneTimeout: "skip"
      });
    }
    if (type === "multiImage") {
      Object.assign(node.props, {
        images: [{ asset: "", threshold: 0.9 }], matchMode: "any",
        timeout: 5000, poll: 300, region: "",
        onMatch: "recognize", onMiss: "continue", failure: "skip",
        offsetX: 0, offsetY: 0
      });
    }
    if (type === "waitClick") {
      Object.assign(node.props, {
        asset: "", threshold: 0.9, region: "", timeout: 10000, poll: 300,
        offsetX: 0, offsetY: 0, afterWait: 0, stable: false, duration: 50,
        clickRetry: 2, retryGap: 300, missLimit: 0,
        onMiss: "skip", failure: "skip"
      });
    }
    if (type === "waitStable") {
      Object.assign(node.props, {
        region: "", precision: "medium", diff: 0.02, frames: 2,
        timeout: 10000, poll: 200, onTimeout: "continue"
      });
    }
    if (type === "imageSwitch") {
      Object.assign(node.props, { timeout: 5000, poll: 300, onMiss: "continue" });
      node.children = [newSwitchCase()];
      node.else = [];
    }
    if (type === "dialogClear") {
      Object.assign(node.props, {
        images: [{ asset: "", threshold: 0.9 }], poll: 200, emptyRounds: 3,
        maxDuration: 0, maxClicks: 0, afterClick: "wait", afterWait: 300,
        clickFailure: "skip", onDone: "continue"
      });
    }
    if (type === "repeatClick") {
      Object.assign(node.props, {
        x: 960, y: 540, count: 3, interval: 300, jitter: 0, duration: 50, failure: "skip"
      });
    }
    if (type === "waitEvent") {
      Object.assign(node.props, {
        mode: "duration", asset: "", threshold: 0.9, region: "",
        duration: 60000, poll: 1000, heartbeat: 30000, onTimeout: "continue"
      });
    }
    if (type === "anchor") node.props.name = "锚点1";
    if (type === "pause") Object.assign(node.props, { text: "", toast: true });
    if (type === "onError") {
      Object.assign(node.props, { mode: "stop", retries: 1, delay: 1000 });
      node.children = [];
    }
    return node;
  }

  /** 图片分支的单个命中项：素材 + 阈值，children 为命中后要执行的步骤。 */
  function newSwitchCase() {
    return {
      id: uid(),
      type: "switchCase",
      title: "命中分支",
      enabled: true,
      props: { asset: "", threshold: 0.9, region: "", click: false, failure: "skip" },
      children: []
    };
  }

  function switchCases(node) {
    return (node?.children || []).filter(child => child.type === "switchCase");
  }

  function switchCaseAt(node, index) {
    return switchCases(node)[index] || null;
  }

  function nodeProperties(node) {
    return { ...node.props, ...node };
  }

  function nodeTitle(node) {
    if (node.type === "switchCase") {
      const name = String(nodeProperties(node).asset || "").replace(/^images[\\/]/, "");
      return `命中分支 - ${name || "未选择图片"}`;
    }
    if (node.type === "anchor") return `锚点 - ${String(nodeProperties(node).name || "未命名")}`;
    if (node.type === "onError") {
      const m = nodeProperties(node).mode;
      return `异常兜底 - ${m === "restart" ? "出错后重跑" : m === "pause" ? "出错后暂停" : "出错后停止"}`;
    }
    const key = node.type === "repeat" ? `repeat:${nodeProperties(node).mode || "count"}` : node.type;
    const moduleName = catalogFlat.find(def => def[0] === key)?.[1] || node.type;
    return `${moduleName} - ${node.title || moduleName}`;
  }

  /** 命中后点击偏移的摘要文本；X、Y 都为 0 时省略。 */
  function clickOffsetText(props) {
    const x = Number(props?.offsetX) || 0;
    const y = Number(props?.offsetY) || 0;
    return x || y ? `（偏移 ${x}, ${y}）` : "";
  }

  function formatSec(value) {
    const n = Number(value);
    if (!Number.isFinite(n) || n === 0) return "0";
    return Number.isInteger(n) ? String(n) : String(parseFloat(n.toFixed(6)));
  }

  function nodeSummary(node) {
    const p = nodeProperties(node);
    switch (node.type) {
      case "sequence": return `${countLeaves(node)} 个动作 · 按序执行`;
      case "repeat": return `轮间隔 ${p.interval || 0} ms · ${(node.children || []).length} 个步骤`;
      case "click": return `X ${p.x || 0} / Y ${p.y || 0}`;
      case "swipe": return `滑动 ${p.duration || 300} ms`;
      case "gesture": return `${(p.points || []).length} 个轨迹点 · ${p.duration || 300} ms`;
      case "wait": return `等待 ${p.duration || 1000} ms`;
      case "condition": return `${p.conditionKind === "text" ? "文字存在" : "图片存在"} · ${p.conditionValue || "未设置"}${(p.combine || "single") === "single" && p.click ? ` · 命中后点击${clickOffsetText(p)}` : ""}`;
      case "image": return `${p.asset || "未选择素材"} · ${p.onMatch === "click" ? `命中后点击${clickOffsetText(p)}` : "仅识别"}`;
      case "imageNearCenter": return `${p.asset || "未选择素材"} · 取离屏幕中心最近 · ${p.onMatch === "click" ? `命中后点击${clickOffsetText(p)}` : "仅识别"}`;
      case "imageStreak": {
        const timeout = Number(p.timeoutSec ?? 10);
        const timeoutText = timeout > 0 ? `最长 ${formatSec(timeout)} 秒` : "不限时";
        const matchText = p.onMatch === "click" ? `命中后点击${clickOffsetText(p)}` : "仅识别";
        return `${p.asset || "未选择素材"} · 连续 ${p.count ?? 3} 次（间隔 ${formatSec(p.intervalSec ?? 1)} 秒 · ${timeoutText}）· ${matchText}`;
      }
      case "text": return `查找「${p.text || "未填写"}」 · ${p.onMatch === "click" ? "命中后点击" : "仅识别"}`;
      case "waitCondition": return `${p.conditionKind === "text" ? "文字条件" : "图片条件"} · 超时 ${p.timeout || 10000} ms`;
      case "waitImageAppear": return `${p.asset || "未选择素材"} · 出现后继续`;
      case "waitImageGone": return `${p.asset || "未选择素材"} · 消失后继续`;
      case "waitImageAppearGone": {
        const gone = Number(p.goneTimeoutSec ?? 30);
        const goneText = gone > 0 ? `最长 ${formatSec(gone)} 秒` : "不限时";
        return `${p.asset || "未选择素材"} · ${formatSec(p.appearTimeoutSec ?? 5)} 秒内出现后再等消失（${goneText}）`;
      }
      case "multiImage": return `${(p.images || []).length} 张图片 · ${p.matchMode === "all" ? "全部存在" : "任一命中"}${p.onMatch === "click" ? ` · 命中后点击${clickOffsetText(p)}` : ""}`;
      case "waitClick": return `${p.asset || "未选择素材"} · ${Number(p.timeout) > 0 ? `最长 ${p.timeout || 10000} ms` : "一直等待"}${p.stable ? " · 点击后等稳定" : ""}${p.duration ? ` · 按下 ${p.duration} ms` : ""}`;
      case "waitStable": return `画面稳定 · 最长 ${p.timeout ?? 10000} ms`;
      case "imageSwitch": return `${(node.children || []).filter(c => c.type === "switchCase").length} 个命中分支 · 超时 ${p.timeout ?? 5000} ms`;
      case "switchCase": return `${String(p.asset || "").replace(/^images[\\/]/, "") || "未选择素材"}${p.click ? " · 命中后点击" : ""}`;
      case "dialogClear": return `${(p.images || []).length} 张弹窗图片 · 连续 ${p.emptyRounds ?? 3} 轮无命中结束`;
      case "repeatClick": return `连点 ${p.count || 3} 次 · X ${p.x || 0} / Y ${p.y || 0}`;
      case "waitEvent": return p.mode === "imageAppear" ? `${p.asset || "未选择素材"} · 出现后继续`
        : p.mode === "imageGone" ? `${p.asset || "未选择素材"} · 消失后继续`
        : p.mode === "forever" ? "一直等待到停止"
        : `等待 ${p.duration || 60000} ms`;
      case "anchor": return `跳转目标：${p.name || "未命名"}`;
      case "onError": return p.mode === "restart"
        ? `出错时执行 ${(node.children || []).length} 个步骤后重跑 ${p.retries ?? 1} 次`
        : p.mode === "pause"
          ? `出错时执行 ${(node.children || []).length} 个步骤后暂停（继续后重跑 ${p.retries ?? 1} 次）`
          : `出错时执行 ${(node.children || []).length} 个步骤后停止`;
      case "log": return p.text || "记录日志";
      case "toastLog": return p.text || "弹窗提示";
      case "pause": return p.text || "暂停任务，点击继续后往下执行";
      case "stop": return "停止当前任务与剩余队列";
      case "continue": return "跳过本轮余下步骤";
      case "break": return "退出最近一层循环";
      case "endRound": return "完成当前整任务轮次";
      default: return node.type;
    }
  }

  function assetUrl(asset) {
    const name = asset.replace(/^images[\\/]/, "");
    return `${taskPath()}/images/${encodeURIComponent(name)}`;
  }

  function assetPreviewUrl(asset, version = assets?.find(item => item.name === asset)?.version) {
    return `${assetUrl(asset)}?v=${encodeURIComponent(version || "")}.${assetRevision}`;
  }

  function taskAssetPreviewUrl(taskName, asset) {
    const name = asset.name.replace(/^images[\\/]/, "");
    return `/api/tasks/${encodeURIComponent(taskName)}/images/${encodeURIComponent(name)}?v=${encodeURIComponent(asset.version || "")}.${assetRevision}`;
  }

  function historyAssetUrl(id) {
    return `${taskPath()}/image-history/${encodeURIComponent(id)}`;
  }

  function previewAsset(asset, historyId = null) {
    const url = historyId ? historyAssetUrl(historyId) : assetPreviewUrl(asset);
    showModal(`
      <div class="modal-head">
        <div><h3>${historyId ? "历史素材预览" : "图片预览"}</h3><p>${esc(asset)}</p></div>
        <button class="modal-close" data-close-modal>×</button>
      </div>
      <div class="modal-body image-preview-body">
        <img class="image-preview-img" src="${esc(url)}" alt="${esc(asset)}">
      </div>
      <div class="modal-actions image-preview-actions">
        ${historyId ? `<button class="primary-button" data-restore-asset="${esc(historyId)}">移回素材</button>`
          : `<button class="primary-button" data-crop-asset="${esc(asset)}">裁剪图片</button>`}
      </div>`, true);
  }

  function countLeaves(node) {
    if (node.enabled === false) return 0;
    if (node.type === "switchCase") return (node.children || []).reduce((sum, child) => sum + countLeaves(child), 0);
    if (node.children?.length) return node.children.reduce((sum, child) => sum + countLeaves(child), 0);
    if (node.then?.length || node.else?.length) {
      return [...(node.then || []), ...(node.else || [])].reduce((sum, child) => sum + countLeaves(child), 0);
    }
    return 1;
  }

  function nodeSymbol(type) {
    return ({ click: "⌖", swipe: "↗", gesture: "〰", wait: "◷", repeat: "↻", condition: "⑂", image: "▧", imageNearCenter: "◎", imageStreak: "◈", text: "T", waitCondition: "⌛", waitImageAppear: "▧", waitImageGone: "◌", waitImageAppearGone: "◑", multiImage: "▦", sequence: "≡", log: "≡", toastLog: "💬", pause: "⏸", stop: "■", waitClick: "▧", waitStable: "◎", imageSwitch: "⇄", switchCase: "◇", dialogClear: "✕", repeatClick: "⌖", waitEvent: "⏳", anchor: "⚑", onError: "⚠" })[type] || "•";
  }

  function listAt(parentId, slot) {
    if (!parentId) return flow.nodes;
    const found = findNode(parentId);
    if (!found) return null;
    return slot === "then" ? found.node.then : slot === "else" ? found.node.else : found.node.children;
  }

  function findNode(id, nodes = flow?.nodes || [], parentId = null, slot = "children") {
    for (let index = 0; index < nodes.length; index++) {
      const node = nodes[index];
      if (node.id === id) return { node, list: nodes, index, parentId, slot };
      for (const childSlot of ["children", "then", "else"]) {
        if (!node[childSlot]) continue;
        const found = findNode(id, node[childSlot], node.id, childSlot);
        if (found) return found;
      }
    }
    return null;
  }

  function containsNode(node, parentId) {
    if (!parentId) return false;
    if (node.id === parentId) return true;
    return ["children", "then", "else"].some(slot =>
      (node[slot] || []).some(child => containsNode(child, parentId))
    );
  }

  function dropZone(parentId, slot, index) {
    return `<div class="drop-zone" data-drop data-parent="${esc(parentId || "")}" data-slot="${slot}" data-index="${index}" title="插入模块"></div>`;
  }

  function renderList(nodes, parentId, slot, prefix) {
    return `<div class="flow-list" data-flow-list data-parent="${esc(parentId || "")}" data-slot="${slot}" data-length="${nodes.length}">${nodes.map((node, index) =>
      dropZone(parentId, slot, index) + renderNode(node, prefix ? `${prefix}.${index + 1}` : `${index + 1}`)
    ).join("")}${dropZone(parentId, slot, nodes.length)}</div>`;
  }

  function renderNode(node, number) {
    const isContainer = ["sequence", "repeat", "condition", "imageSwitch", "onError"].includes(node.type);
    const isExpanded = expanded.has(node.id);
    const title = nodeTitle(node);
    const asset = (node.type === "image" || node.type === "imageNearCenter" || node.type === "imageStreak") ? (nodeProperties(node).asset || "") : "";
    const symbol = asset
      ? `<button class="node-symbol image node-thumbnail" data-preview-asset="${esc(asset)}" title="预览 ${esc(asset)}"><img src="${esc(assetPreviewUrl(asset))}" alt="${esc(asset)}"></button>`
      : `<span class="node-symbol ${node.type}">${nodeSymbol(node.type)}</span>`;
    let children = "";
    if (isContainer && isExpanded) {
      if (node.type === "onError") {
        children = `
          <div class="children">
            <div class="branch-label">⚠ 出错时执行（不参与正常顺序）</div>
            ${renderList(node.children || [], node.id, "children", `${number}.1`)}
            <button class="inline-add" data-inline-add data-parent="${node.id}" data-slot="children">＋ 添加兜底步骤</button>
          </div>`;
      } else if (node.type === "imageSwitch") {
        const cases = switchCases(node);
        children = `
          <div class="children">
            ${cases.map((item, index) => `
              <div class="branch-label">命中 ${index + 1}：${esc(String(item.props?.asset || "未选择图片").replace(/^images[\\/]/, ""))}${item.props?.click ? " · 命中后点击" : ""}</div>
              ${renderList(item.children || [], item.id, "children", `${number}.${index + 1}`)}
              <button class="inline-add" data-inline-add data-parent="${item.id}" data-slot="children">＋ 添加命中 ${index + 1} 的步骤</button>`).join("")}
            <div class="branch-label">− 都不命中</div>
            ${renderList(node.else || [], node.id, "else", `${number}.0`)}
            <button class="inline-add" data-inline-add data-parent="${node.id}" data-slot="else">＋ 添加都不命中的步骤</button>
          </div>`;
      } else if (node.type === "condition") {
        children = `
          <div class="children">
            <div class="branch-label">✓ 条件成立</div>
            ${renderList(node.then || [], node.id, "then", `${number}.1`)}
            <button class="inline-add" data-inline-add data-parent="${node.id}" data-slot="then">＋ 添加成立时的步骤</button>
            <div class="branch-label">− 否则</div>
            ${renderList(node.else || [], node.id, "else", `${number}.2`)}
            <button class="inline-add" data-inline-add data-parent="${node.id}" data-slot="else">＋ 添加否则的步骤</button>
          </div>`;
      } else {
        children = `
          <div class="children">
            ${node.type === "repeat" ? '<div class="loop-label"><span>循环体</span><span>整组重复 ↺</span></div>' : ""}
            ${renderList(node.children || [], node.id, "children", number)}
            <button class="inline-add" data-inline-add data-parent="${node.id}" data-slot="children">＋ 添加到${node.type === "repeat" ? "循环体" : "顺序组"}</button>
          </div>`;
      }
    }
    const badge = node.type === "repeat"
      ? `<span class="node-badge">${(node.props?.mode || "count") === "count" ? `×${node.props?.count || 1}` : "循环"}</span>`
      : node.type === "imageSwitch"
        ? `<span class="node-badge">${switchCases(node).length} 分支</span>`
        : "";
    return `
      <div class="flow-node${node.enabled === false ? " disabled" : ""}${selectedId === node.id ? " selected" : ""}" data-type="${node.type}" data-node="${node.id}">
        <div class="flow-row">
          <div class="drag-handle" data-drag="${node.id}" title="拖动排序">⋮⋮</div>
          ${symbol}
          <button class="node-main" data-select="${node.id}">
            <span class="node-title"><span class="node-number">${number}</span>${esc(title)}</span>
            <span class="node-summary">${esc(nodeSummary(node))}</span>
          </button>
          ${badge}
          ${isContainer ? `<button class="node-fold" data-fold="${node.id}">${isExpanded ? "⌄" : "›"}</button>` : ""}
        </div>
        ${children}
      </div>`;
  }

  function renderFlowEditor() {
    const nodes = flow?.nodes || [];
    const previousInspector = dom.content.querySelector(".inspector");
    const inspectorScroll = previousInspector?.dataset.step === selectedId ? previousInspector.scrollTop : 0;
    dom.content.innerHTML = `
      <div class="flow-workspace${selectedId ? " has-selection" : ""}">
        <aside class="flow-library">
          <h3 class="panel-title">模块库</h3>
          <p class="panel-sub">插入到 ${targetLabel(insertTarget)}</p>
          ${renderLibraryViewTabs()}
          ${renderLibraryContent()}
          <p class="panel-sub" style="margin-top:10px">拖到流程插入线添加；步骤可拖动左侧把手排序。</p>
        </aside>
        <section class="flow-canvas" tabindex="0" aria-label="流程画布">
          <div class="canvas-stage">
            <div class="boundary"><span class="boundary-dot"></span><span>开始</span><span class="boundary-line"></span><span>从上到下执行</span></div>
            ${nodes.length ? renderList(nodes, null, "children", "") : `
              <div class="empty-flow" data-drop data-parent="" data-slot="children" data-index="0">
                <div class="empty-plus">＋</div>
                <h3>开始搭建流程</h3>
                <p>从模块库添加步骤，支持顺序、循环、条件与屏幕识别。</p>
                <button class="primary-button" data-open-library style="margin-top:14px">添加第一个模块</button>
              </div>`}
            <div class="boundary end"><span class="boundary-dot"></span><span>本轮完成</span><span class="boundary-line"></span></div>
          </div>
          <div class="canvas-hint" aria-hidden="true">拖动空白平移 · Ctrl / ⌘ + 滚轮缩放</div>
          <div class="canvas-controls" data-canvas-controls role="group" aria-label="画布操作">
            <button class="canvas-mobile-add" data-open-library>＋ 模块</button>
            <button data-canvas-action="undo" title="撤销上一步（Ctrl / ⌘ + Z）" aria-label="撤销上一步" ${flowUndoStack.length ? "" : "disabled"}>↶<span class="history-label"> 撤销</span></button>
            <button data-canvas-action="redo" title="重做上一步（Ctrl + Y 或 Ctrl / ⌘ + Shift + Z）" aria-label="重做上一步" ${flowRedoStack.length ? "" : "disabled"}>↷<span class="history-label"> 重做</span></button>
            <button data-canvas-action="out" title="缩小" aria-label="缩小">−</button>
            <span class="canvas-zoom">100%</span>
            <button data-canvas-action="in" title="放大" aria-label="放大">＋</button>
            <button data-canvas-action="fit" title="适应画布">适应</button>
            <button data-canvas-action="reset" title="回到流程起点并恢复 100%">起点</button>
          </div>
        </section>
        <aside class="inspector" data-step="${esc(selectedId)}">${renderInspector()}</aside>
      </div>`;
    dom.content.querySelector(".inspector").scrollTop = inspectorScroll;
    const canvas = dom.content.querySelector(".flow-canvas");
    bindCanvas(canvas);
    applyCanvasView(canvas);
  }

  const minCanvasZoom = 0.08;
  const maxCanvasZoom = 2;

  function viewForCanvas(canvas) {
    const id = canvas.dataset.groupCanvas;
    if (!id) return canvasView;
    if (!groupCanvasViews.has(id)) groupCanvasViews.set(id, { x: 0, y: 32, zoom: 1 });
    return groupCanvasViews.get(id);
  }

  function applyCanvasView(canvas) {
    const { x, y, zoom } = viewForCanvas(canvas);
    canvas.style.setProperty("--canvas-x", `${x}px`);
    canvas.style.setProperty("--canvas-y", `${y}px`);
    canvas.style.setProperty("--canvas-zoom", zoom);
    canvas.style.setProperty("--grid-size", `${Math.max(10, 24 * zoom)}px`);
    canvas.querySelector(".canvas-zoom").textContent = `${Math.round(zoom * 100)}%`;
    canvas.querySelector('[data-canvas-action="out"]').disabled = zoom <= minCanvasZoom;
    canvas.querySelector('[data-canvas-action="in"]').disabled = zoom >= maxCanvasZoom;
  }

  function moveCanvas(canvas, dx, dy, factor = 1, anchorX, anchorY) {
    const view = viewForCanvas(canvas);
    const bounds = canvas.getBoundingClientRect();
    const pivotX = (anchorX ?? bounds.left + bounds.width / 2) - bounds.left - bounds.width / 2;
    const pivotY = (anchorY ?? bounds.top + bounds.height / 2) - bounds.top;
    const zoom = Math.max(minCanvasZoom, Math.min(maxCanvasZoom, view.zoom * factor));
    const ratio = zoom / view.zoom;
    view.x = pivotX - (pivotX - view.x) * ratio + dx;
    view.y = pivotY - (pivotY - view.y) * ratio + dy;
    view.zoom = zoom;
    applyCanvasView(canvas);
  }

  function canvasAction(canvas, action) {
    if (action === "undo") {
      undoFlowEdit();
      return;
    }
    if (action === "redo") {
      redoFlowEdit();
      return;
    }
    if (action === "in" || action === "out") {
      moveCanvas(canvas, 0, 0, action === "in" ? 1.2 : 1 / 1.2);
      return;
    }
    if (action === "fit") {
      const stage = canvas.querySelector(".canvas-stage");
      const zoom = Math.min(1, (canvas.clientWidth - 24) / stage.offsetWidth, (canvas.clientHeight - 96) / stage.offsetHeight);
      Object.assign(viewForCanvas(canvas), { x: 0, y: 22, zoom: Math.max(minCanvasZoom, zoom) });
    } else {
      Object.assign(viewForCanvas(canvas), { x: 0, y: 32, zoom: 1 });
    }
    applyCanvasView(canvas);
  }

  function revealCanvasNode(id) {
    const canvas = dom.content.querySelector(".flow-canvas");
    const row = canvas?.querySelector(`[data-node="${CSS.escape(id)}"] > .flow-row`);
    revealCanvasElement(canvas, row);
  }

  function revealCanvasElement(canvas, row) {
    if (!row) return;
    const bounds = canvas.getBoundingClientRect();
    const node = row.getBoundingClientRect();
    const bottom = bounds.bottom - 62;
    if (node.top < bounds.top + 12 || node.bottom > bottom || node.right < bounds.left || node.left > bounds.right) {
      moveCanvas(canvas, bounds.left + bounds.width / 2 - (node.left + node.width / 2),
        bounds.top + (bottom - bounds.top) / 2 - (node.top + node.height / 2));
    }
  }

  function bindCanvas(canvas) {
    const pointers = new Map();
    let moved = false;
    let suppressClick = false;

    canvas.addEventListener("wheel", event => {
      if (busy || event.target.closest("[data-canvas-controls]")) return;
      event.preventDefault();
      const unit = event.deltaMode === 1 ? 16 : event.deltaMode === 2 ? canvas.clientHeight : 1;
      if (event.ctrlKey || event.metaKey) {
        if (!drag) moveCanvas(canvas, 0, 0, Math.exp(-event.deltaY * unit * 0.002), event.clientX, event.clientY);
      } else {
        const sideways = event.shiftKey && !event.deltaX;
        moveCanvas(canvas, -(sideways ? event.deltaY : event.deltaX) * unit, sideways ? 0 : -event.deltaY * unit);
        if (drag?.active && drag.point) {
          if (["task", "group-task"].includes(drag.kind)) updateTaskDrop(drag.point.x, drag.point.y);
          else updateModuleDrop(drag.point.x, drag.point.y);
        }
      }
    }, { passive: false });

    canvas.addEventListener("pointerdown", event => {
      if (busy || drag || event.target.closest("[data-canvas-controls]")) return;
      const touch = event.pointerType === "touch";
      const forced = !touch && (canvasPanKey || event.button === 1);
      if (event.button !== 0 && event.button !== 1) return;
      if (!forced && event.target.closest(touch ? "[data-drag],.task-entry" : "button,[data-drop],[data-drag],.task-entry")) return;
      if (pointers.size && (!touch || pointers.size >= 2)) return;
      if (!pointers.size) {
        moved = false;
        suppressClick = false;
      }
      pointers.set(event.pointerId, { x: event.clientX, y: event.clientY });
      if (!touch || pointers.size > 1) {
        if (pointers.size > 1) moved = true;
        pointers.forEach((_, id) => canvas.setPointerCapture(id));
      }
      if (forced) event.preventDefault();
      event.stopPropagation();
    });

    canvas.addEventListener("pointermove", event => {
      const previous = pointers.get(event.pointerId);
      if (!previous) return;
      const dx = event.clientX - previous.x;
      const dy = event.clientY - previous.y;
      if (!moved && Math.hypot(dx, dy) < 4) return;
      moved = true;
      canvas.classList.add("panning");
      if (!canvas.hasPointerCapture(event.pointerId)) canvas.setPointerCapture(event.pointerId);
      const other = [...pointers].find(([id]) => id !== event.pointerId)?.[1];
      if (other) {
        const oldDistance = Math.hypot(previous.x - other.x, previous.y - other.y);
        const distance = Math.hypot(event.clientX - other.x, event.clientY - other.y);
        moveCanvas(canvas, dx / 2, dy / 2, distance / Math.max(oldDistance, 1),
          (previous.x + other.x) / 2, (previous.y + other.y) / 2);
      } else {
        moveCanvas(canvas, dx, dy);
      }
      pointers.set(event.pointerId, { x: event.clientX, y: event.clientY });
      event.preventDefault();
    });

    function endPan(event) {
      if (!pointers.delete(event.pointerId)) return;
      if (moved) {
        suppressClick = true;
        setTimeout(() => { suppressClick = false; }, 0);
      }
      if (!pointers.size) canvas.classList.remove("panning");
    }
    canvas.addEventListener("pointerup", endPan);
    canvas.addEventListener("pointercancel", endPan);
    canvas.addEventListener("lostpointercapture", event => {
      if (event.target === canvas) endPan(event);
    });
    canvas.addEventListener("click", event => {
      if (!suppressClick) return;
      event.preventDefault();
      event.stopPropagation();
    }, true);
    canvas.addEventListener("auxclick", event => {
      if (event.button === 1) event.preventDefault();
    });
    canvas.addEventListener("keydown", event => {
      if (event.target !== canvas || busy) return;
      const arrows = { ArrowUp: [0, 48], ArrowDown: [0, -48], ArrowLeft: [48, 0], ArrowRight: [-48, 0] };
      if (arrows[event.key]) moveCanvas(canvas, ...arrows[event.key]);
      else if (event.key === "Home") canvasAction(canvas, "reset");
      else if (event.key === "+" || event.key === "=") canvasAction(canvas, "in");
      else if (event.key === "-") canvasAction(canvas, "out");
      else return;
      event.preventDefault();
    });
  }

  document.addEventListener("keydown", event => {
    if (event.code !== "Space" || (mode !== "flow" && dom.groupsPage.hidden) || busy || !dom.modal.hidden ||
        (event.target !== document.body && !event.target.matches?.(".flow-canvas"))) return;
    canvasPanKey = true;
    event.preventDefault();
  });
  document.addEventListener("keyup", event => {
    if (event.code === "Space") canvasPanKey = false;
  });
  window.addEventListener("blur", () => { canvasPanKey = false; });

  document.addEventListener("keydown", event => {
    if (!dom.groupsPage.hidden) return;
    if ((event.ctrlKey || event.metaKey) && !event.altKey && mode === "flow" &&
        !busy && !drag && dom.modal.hidden && !isTextEditingTarget(event.target) &&
        ["z", "y"].includes(event.key.toLowerCase())) {
      event.preventDefault();
      if (event.key.toLowerCase() === "y" || event.shiftKey) redoFlowEdit();
      else undoFlowEdit();
      return;
    }
    if ((event.key !== "Delete" && event.key !== "Backspace") || mode !== "flow" ||
        !selectedId || busy || !dom.modal.hidden) return;
    if (isTextEditingTarget(event.target)) return;
    if (deleteSelectedNode()) event.preventDefault();
  });

  function renderCategoryTabs() {
    return `<div class="segmented">${Object.keys(catalog).map(key =>
      `<button class="${category === key ? "active" : ""}" data-category="${key}">${categoryNames[key]}</button>`
    ).join("")}</div>`;
  }

  function renderLibraryCards(categoryKey) {
    return catalog[categoryKey].map(def => {
      const index = catalogFlat.findIndex(item => item === def);
      const [rawType] = def[0].split(":");
      return `<div class="library-card" data-add-def="${index}">
        <div class="library-card-button" title="${esc(def[2])}">
          <span class="symbol ${rawType}">${nodeSymbol(rawType)}</span>
          <strong>${esc(def[1])}</strong><small>${esc(def[2])}</small>
        </div>
        <span class="library-drag" data-library-drag title="拖动模块" aria-label="拖入 ${esc(def[1])}">⠿</span>
      </div>`;
    }).join("");
  }

  function targetLabel(target) {
    if (!target.parentId) return "主流程末尾";
    const found = findNode(target.parentId);
    const scope = target.slot === "then"
      ? "条件成立"
      : target.slot === "else"
        ? (found?.node?.type === "imageSwitch" ? "都不命中" : "否则")
        : found?.node?.type === "onError"
          ? "出错时执行"
          : "容器内部";
    return `${found ? nodeTitle(found.node) : "当前容器"} · ${scope}`;
  }

  function renderInspector() {
    const found = selectedId ? findNode(selectedId) : null;
    if (!found) {
      return `<h3 class="panel-title">步骤参数</h3><p class="panel-sub">选择流程中的步骤或容器进行配置。</p>
        <button class="secondary-button batch-enabled-empty" data-batch-enable ${flow?.nodes?.length ? "" : "disabled"}>批量设置启用状态</button>
        <div class="inspector-empty">找图与找字默认仅识别，可单独选择“点击命中位置”。</div>`;
    }
    const node = found.node;
    const p = nodeProperties(node);
    let fields = "";
    if (["click", "swipe", "gesture"].includes(node.type)) {
      if (node.type === "gesture") {
        fields += numberField("手势时长 ms", "duration", p.duration ?? 300, 60000, 1);
        const points = (Array.isArray(p.points) ? p.points : []).map(point => `${point[0]},${point[1]}`).join("; ");
        fields += `<label class="field"><span>轨迹点（x,y；用分号分隔）</span><textarea class="input" rows="3" data-gesture-points>${esc(points)}</textarea></label>`;
      } else {
        fields += fieldPair(
          numberField(node.type === "swipe" ? "起点 X" : "X 坐标", "x", p.x || 0),
          numberField(node.type === "swipe" ? "起点 Y" : "Y 坐标", "y", p.y || 0)
        );
        if (node.type === "swipe") {
          fields += fieldPair(numberField("终点 X", "endX", p.endX || 0), numberField("终点 Y", "endY", p.endY || 0));
        }
        fields += numberField(node.type === "swipe" ? "滑动时长 ms" : "按下时长 ms", "duration", p.duration || 0);
      }
      fields += retryFields(p);
      fields += choiceField("操作失败时", "failure", [["stop", "停止报错"], ["skip", "记录跳过"], ...failureActions()], p.failure || "skip");
    }
    if (node.type === "wait") fields += numberField("等待时间 ms", "duration", p.duration || 1000);
    if (node.type === "log") {
      fields += textField("日志内容", "text", p.text || "");
      fields += choiceField("日志等级", "level", [["info", "信息"], ["warn", "警告"], ["error", "错误"]], p.level || "info");
    }
    if (node.type === "toastLog") {
      fields += textField("提示内容", "text", p.text || "");
      fields += fieldNote("运行时会显示系统短提示并写入日志，不会阻塞任务执行。");
    }
    if (node.type === "repeat") {
      fields += choiceField("循环方式", "mode", [
        ["count", "按次数"], ["while", "条件成立"], ["until", "直到满足"], ["forever", "持续"]
      ], p.mode || "count");
      if ((p.mode || "count") === "count") {
        fields += numberField("重复次数", "count", p.count || 1);
      } else if (["while", "until"].includes(p.mode)) {
        fields += conditionFields(p);
        fields += fieldPair(
          numberField("最多执行次数", "maxIterations", p.maxIterations || 0),
          numberField("最长时长 ms", "maxDuration", p.maxDuration || 0)
        );
      }
      fields += numberField("轮间隔 ms", "interval", p.interval || 0);
    }
    if (node.type === "condition") fields += conditionFields(p, true);
    if (node.type === "image" || node.type === "imageNearCenter") {
      fields += assetField(p.asset || "");
      fields += thresholdField("匹配阈值 %", "threshold", p.threshold);
      if (node.type === "imageNearCenter") {
        fields += fieldNote("同一张图片出现多次时，取离屏幕中心最近的一个，而不是分数最高的。");
      }
    }
    if (node.type === "imageStreak") {
      fields += assetField(p.asset || "");
      fields += thresholdField("匹配阈值 %", "threshold", p.threshold);
      fields += textField("识别区域 [X,Y,宽,高]", "region", p.region || "");
      fields += numberField("连续次数 n", "count", p.count ?? 3, 999, 1);
      fields += fieldPair(
        numberField("检测间隔 m（秒）", "intervalSec", p.intervalSec ?? 1, 3600, 0.05, "any"),
        numberField("最长检查 x（秒，0 不限时）", "timeoutSec", p.timeoutSec ?? 10, 86400, 0, "any")
      );
      fields += fieldNote("按间隔 m 秒检测 n 次，全部看到才算命中；中途有一次没看到会重新从第 1 次计数，直到超过最长检查时间 x 秒。");
      fields += retryFields(p);
      fields += choiceField("命中后", "onMatch", [["recognize", "仅识别"], ["click", "点击命中位置"]], p.onMatch || "recognize");
      fields += choiceField("超时未命中时", "onMiss", [["continue", "继续执行"], ["stop", "停止报错"], ...failureActions()], p.onMiss || "continue");
      if ((p.onMatch || "recognize") === "click") {
        fields += fieldPair(
          numberField("点击偏移 X", "offsetX", p.offsetX || 0, 2000, -2000),
          numberField("点击偏移 Y", "offsetY", p.offsetY || 0, 2000, -2000)
        );
        fields += choiceField("点击失败时", "failure", [["stop", "停止报错"], ["skip", "记录跳过"], ...failureActions()], p.failure || "skip");
      }
    }
    if (node.type === "text") {
      fields += textField("查找文字", "text", p.text || "");
      fields += choiceField("匹配方式", "match", [["contains", "包含"], ["exact", "完全相同"]], p.match || "contains");
    }
    if (node.type === "waitCondition") {
      fields += conditionFields(p);
      fields += fieldPair(numberField("最长等待 ms", "timeout", p.timeout || 10000), numberField("轮询间隔 ms", "poll", p.poll || 300));
      fields += retryFields(p);
      fields += choiceField("超时后", "onTimeout", [["stop", "停止报错"], ["skip", "记录跳过"], ["continue", "继续下一步"], ...failureActions()], p.onTimeout || "skip");
    }
    if (node.type === "waitImageAppear" || node.type === "waitImageGone") {
      fields += assetField(p.asset || "");
      fields += thresholdField("匹配阈值 %", "threshold", p.threshold);
      fields += textField("识别区域 [X,Y,宽,高]", "region", p.region || "");
      fields += fieldPair(numberField("最长等待 ms", "timeout", p.timeout || 10000), numberField("轮询间隔 ms", "poll", p.poll || 300));
      fields += retryFields(p);
      fields += choiceField("超时后", "onTimeout", [["stop", "停止报错"], ["skip", "记录跳过"], ["continue", "继续下一步"], ...failureActions()], p.onTimeout || "skip");
    }
    if (node.type === "waitImageAppearGone") {
      fields += assetField(p.asset || "");
      fields += thresholdField("匹配阈值 %", "threshold", p.threshold);
      fields += textField("识别区域 [X,Y,宽,高]", "region", p.region || "");
      fields += fieldPair(
        numberField("等待出现 n（秒）", "appearTimeoutSec", p.appearTimeoutSec ?? 5, 86400, 0.05, "any"),
        numberField("等待消失（秒，0 一直等）", "goneTimeoutSec", p.goneTimeoutSec ?? 30, 86400, 0, "any")
      );
      fields += numberField("轮询间隔 ms", "poll", p.poll ?? 300, null, 50);
      fields += fieldNote("先在 n 秒内等待图片出现；出现后再持续检测，直到图片消失或超过消失等待时长。");
      fields += retryFields(p);
      fields += choiceField("未出现超时后", "onAppearTimeout", [["stop", "停止报错"], ["skip", "记录跳过"], ["continue", "继续下一步"], ...failureActions()], p.onAppearTimeout || "skip");
      fields += choiceField("未消失超时后", "onGoneTimeout", [["stop", "停止报错"], ["skip", "记录跳过"], ["continue", "继续下一步"], ...failureActions()], p.onGoneTimeout || "skip");
    }
    if (node.type === "multiImage") {
      fields += choiceField("匹配方式", "matchMode", [["any", "任一命中"], ["all", "全部存在"]], p.matchMode || "any");
      fields += multiImageFields(p);
      fields += textField("识别区域 [X,Y,宽,高]", "region", p.region || "");
      fields += fieldPair(numberField("最长等待 ms", "timeout", p.timeout || 5000), numberField("轮询间隔 ms", "poll", p.poll || 300));
      fields += choiceField("命中后", "onMatch", [["recognize", "仅识别"], ["click", "点击命中图片"]], p.onMatch || "recognize");
      fields += retryFields(p);
      fields += choiceField("未命中时", "onMiss", [["continue", "继续执行"], ["stop", "停止报错"], ...failureActions()], p.onMiss || "continue");
      if ((p.onMatch || "recognize") === "click") {
        fields += fieldPair(
          numberField("点击偏移 X", "offsetX", p.offsetX || 0, null, -2000),
          numberField("点击偏移 Y", "offsetY", p.offsetY || 0, null, -2000)
        );
        fields += choiceField("点击失败时", "failure", [["stop", "停止报错"], ["skip", "记录跳过"], ...failureActions()], p.failure || "skip");
      }
    }
    if (node.type === "waitClick") {
      fields += assetField(p.asset || "");
      fields += thresholdField("匹配阈值 %", "threshold", p.threshold);
      fields += textField("识别区域 [X,Y,宽,高]", "region", p.region || "");
      fields += fieldPair(
        numberField("最长等待 ms", "timeout", p.timeout ?? 10000),
        numberField("轮询间隔 ms", "poll", p.poll || 300)
      );
      fields += fieldNote("最长等待填 0 表示一直等到手动停止。");
      fields += fieldPair(
        numberField("点击偏移 X", "offsetX", p.offsetX || 0, null, -2000),
        numberField("点击偏移 Y", "offsetY", p.offsetY || 0, null, -2000)
      );
      fields += numberField("按下时长 ms", "duration", p.duration ?? 50, 60000, 1);
      fields += choiceField("点击后等待", "stable", [["false", "固定时长"], ["true", "等界面稳定"]], p.stable ? "true" : "false");
      fields += fieldPair(
        numberField("点击后等待 ms", "afterWait", p.afterWait ?? 0),
        numberField("点击重定位次数", "clickRetry", p.clickRetry ?? 2, 5)
      );
      fields += fieldPair(
        numberField("未命中上限", "missLimit", p.missLimit || 0),
        numberField("失败重试次数", "retries", p.retries ?? 0, 5)
      );
      fields += numberField("重试间隔 ms", "retryGap", p.retryGap ?? 300);
      fields += fieldNote("未命中上限 0 表示不限；点击失败会先重新定位，再按失败重试次数整体重试。");
      fields += choiceField("未命中时", "onMiss", [["stop", "停止报错"], ["skip", "记录跳过"], ["continue", "继续下一步"], ...failureActions()], p.onMiss || "skip");
      fields += choiceField("重定位后仍点击失败", "failure", [["stop", "停止报错"], ["skip", "记录跳过"], ["pause_retry", "暂停后重试"], ["pause", "暂停后继续"]], p.failure || "skip");
    }
    if (node.type === "waitStable") {
      fields += textField("检测区域 [X,Y,宽,高]", "region", p.region || "");
      fields += choiceField("采样精度", "precision", [["low", "低"], ["medium", "中"], ["high", "高"]], p.precision || "medium");
      fields += thresholdField("变化阈值 %", "diff", p.diff ?? 0.02);
      fields += fieldPair(
        numberField("连续稳定帧数", "frames", p.frames || 2, 10),
        numberField("检查间隔 ms", "poll", p.poll || 200)
      );
      fields += numberField("最长等待 ms", "timeout", p.timeout ?? 10000);
      fields += fieldNote("最长等待填 0 表示一直等到手动停止。");
      fields += retryFields(p);
      fields += choiceField("超时后", "onTimeout", [["stop", "停止报错"], ["continue", "继续下一步"], ...failureActions()], p.onTimeout || "continue");
    }
    if (node.type === "imageSwitch") {
      const cases = switchCases(node);
      fields += fieldPair(
        numberField("最长等待 ms", "timeout", p.timeout ?? 5000),
        numberField("轮询间隔 ms", "poll", p.poll || 300)
      );
      fields += fieldNote("最长等待填 0 表示一直等到手动停止；命中后点击在下面的每个命中项里单独设置。");
      fields += retryFields(p);
      fields += choiceField("都不命中时", "onMiss", [["continue", "执行「都不命中」步骤"], ["stop", "停止报错"], ...failureActions()], p.onMiss || "continue");
      fields += `<div class="multi-image-fields">${cases.map((item, index) => `
        <div class="multi-image-item">
          <div class="multi-image-head"><strong>命中 ${index + 1}</strong>
            <button type="button" class="text-button danger" data-remove-switch-case="${index}" ${cases.length <= 1 ? "disabled" : ""}>移除</button>
          </div>
          ${assetField(item.props?.asset || "", `switchAsset:${index}`, `命中图片 ${index + 1}`)}
          ${thresholdField("匹配阈值 %", `switchThreshold:${index}`, item.props?.threshold ?? 0.9)}
          ${textField("识别区域 [X,Y,宽,高]", `switchRegion:${index}`, item.props?.region || "")}
          <button type="button" class="secondary-button" data-toggle-switch-click="${index}">${item.props?.click ? "命中后点击：已开启" : "命中后点击：关闭"}</button>
        </div>`).join("")}
        <button type="button" class="secondary-button add-match-image" data-add-switch-case>＋ 添加命中分支</button>
      </div>`;
    }
    if (node.type === "switchCase") {
      fields += assetField(p.asset || "");
      fields += thresholdField("匹配阈值 %", "threshold", p.threshold);
      fields += textField("识别区域 [X,Y,宽,高]", "region", p.region || "");
      fields += choiceField("命中后点击", "click", [["false", "不点击"], ["true", "点击命中位置"]], p.click ? "true" : "false");
    }
    if (node.type === "dialogClear") {
      fields += multiImageFields(p);
      fields += fieldPair(
        numberField("单轮间隔 ms", "poll", p.poll || 200),
        numberField("连续无命中轮数", "emptyRounds", p.emptyRounds || 3, 20)
      );
      fields += fieldPair(
        numberField("最长运行 ms", "maxDuration", p.maxDuration || 0),
        numberField("点击上限", "maxClicks", p.maxClicks || 0)
      );
      fields += fieldNote("最长运行和点击上限填 0 表示不限制。");
      fields += choiceField("每次点击后", "afterClick", [["wait", "固定时长"], ["stable", "等界面稳定"]], p.afterClick || "wait");
      fields += numberField("点击后等待 ms", "afterWait", p.afterWait ?? 300);
      fields += choiceField("点击失败", "clickFailure", [["skip", "跳过继续"], ["stop", "停止报错"], ["pause", "暂停后继续"]], p.clickFailure || "skip");
      fields += choiceField("结束后", "onDone", [["continue", "继续下一步"], ["stop", "停止任务"]], p.onDone || "continue");
    }
    if (node.type === "repeatClick") {
      fields += fieldPair(numberField("X 坐标", "x", p.x || 0), numberField("Y 坐标", "y", p.y || 0));
      fields += fieldPair(
        numberField("点击次数", "count", p.count || 3, 999),
        numberField("间隔 ms", "interval", p.interval || 300)
      );
      fields += fieldPair(
        numberField("随机抖动 px", "jitter", p.jitter || 0, 200),
        numberField("按下时长 ms", "duration", p.duration ?? 50)
      );
      fields += retryFields(p);
      fields += choiceField("失败时", "failure", [["stop", "停止报错"], ["skip", "记录跳过"], ...failureActions()], p.failure || "skip");
    }
    if (node.type === "waitEvent") {
      fields += choiceField("等待方式", "mode", [
        ["duration", "固定时长"], ["imageAppear", "直到图片出现"], ["imageGone", "直到图片消失"], ["forever", "一直等待"]
      ], p.mode || "duration");
      if (["imageAppear", "imageGone"].includes(p.mode)) {
        fields += assetField(p.asset || "");
        fields += thresholdField("匹配阈值 %", "threshold", p.threshold);
        fields += textField("识别区域 [X,Y,宽,高]", "region", p.region || "");
      }
      const stillLabel = p.mode === "duration" ? "等待时长 ms" : "最长等待 ms";
      fields += numberField(stillLabel, "duration", p.duration ?? 60000);
      fields += fieldPair(
        numberField("检查间隔 ms", "poll", p.poll || 1000),
        numberField("心跳间隔 ms", "heartbeat", p.heartbeat ?? 30000)
      );
      fields += fieldNote(p.mode === "duration"
        ? "按检查间隔分段等待，并按时输出心跳日志。"
        : "最长等待填 0 表示一直等到条件满足；心跳间隔填 0 表示不输出日志。");
      if (["imageAppear", "imageGone"].includes(p.mode)) {
        fields += retryFields(p);
        fields += choiceField("超时后", "onTimeout", [["stop", "停止报错"], ["continue", "继续下一步"], ...failureActions()], p.onTimeout || "continue");
      }
    }
    if (node.type === "anchor") {
      fields += textField("锚点名称", "name", p.name || "");
      fields += fieldNote("锚点只能放在主流程顶层；失败处理里的「跳转」会从这里继续往下执行。");
    }
    if (node.type === "pause") {
      fields += textField("暂停提示（选填）", "text", p.text || "");
      fields += choiceField("屏幕短提示", "toast", [["true", "弹出提示"], ["false", "仅日志提示"]], p.toast === false ? "false" : "true");
      fields += fieldNote("运行到此步骤会暂停任务并冻结计时；点击悬浮条、控制台或通知栏的「继续」后往下执行，点「停止」直接结束。");
    }
    if (node.type === "onError") {
      fields += choiceField("出错后", "mode", [["stop", "执行兜底步骤后停止"], ["restart", "执行兜底步骤后重跑"], ["pause", "执行兜底步骤后暂停"]], p.mode || "stop");
      fields += fieldPair(
        numberField("重跑次数", "retries", p.retries ?? 1, 5),
        numberField("重跑前等待 ms", "delay", p.delay ?? 1000)
      );
      fields += fieldNote("兜底步骤只在流程出错时执行，不参与正常顺序；选择「执行后暂停」时，处理完点击「继续」将回到开头重跑（受重跑次数限制）。素材缺失、截屏不可用这类错误不会触发兜底。");
    }
    if (["image", "imageNearCenter", "text"].includes(node.type)) {
      fields += textField("识别区域 [X,Y,宽,高]", "region", p.region || "");
      fields += fieldPair(numberField("等待超时 ms", "timeout", p.timeout || 5000), numberField("轮询间隔 ms", "poll", p.poll || 300));
      fields += retryFields(p);
      fields += choiceField("命中后", "onMatch", [["recognize", "仅识别"], ["click", "点击命中位置"]], p.onMatch || "recognize");
      fields += choiceField("未命中时", "onMiss", [["continue", "继续执行"], ["stop", "停止报错"], ...failureActions()], p.onMiss || "continue");
      if ((p.onMatch || "recognize") === "click") {
        if (node.type === "image" || node.type === "imageNearCenter") {
          fields += fieldPair(
            numberField("点击偏移 X", "offsetX", p.offsetX || 0, null, -2000),
            numberField("点击偏移 Y", "offsetY", p.offsetY || 0, null, -2000)
          );
        }
        fields += choiceField("点击失败时", "failure", [["stop", "停止报错"], ["skip", "记录跳过"], ...failureActions()], p.failure || "skip");
      }
    }
    const convertSection = isConvertibleImageType(node.type) ? `
      <div class="field">
        <span>组件类型</span>
        <div class="choice-grid">${convertibleImageTypes.map(type => {
          const def = catalogFlat.find(item => item[0] === type);
          const label = def?.[1] || type;
          return `<button type="button" class="choice${node.type === type ? " active" : ""}" data-convert-type="${esc(type)}">${esc(label)}</button>`;
        }).join("")}</div>
        <p class="field-note">${node.type === "multiImage" && (p.images || []).length > 1
          ? "切换为单图组件时将保留第 1 张有效图片，其余通用参数自动保留。"
          : "可一键互转找图类组件，自动保留图片、阈值、区域等通用参数。"}</p>
      </div>` : "";
    return `
      <h3 class="panel-title">步骤参数</h3>
      <p class="panel-sub">${esc(nodeTitle(node))} · ${esc(node.type)}</p>
      <label class="field"><span>步骤名称</span><input class="input" data-title value="${esc(node.title)}"></label>
      <div class="step-enabled-row">
        <label class="switch-line"><span>启用此步骤</span><input type="checkbox" data-enabled ${node.enabled === false ? "" : "checked"}></label>
        <button class="batch-enabled-button" data-batch-enable>批量设置</button>
      </div>
      ${convertSection}
      ${fields}
      <div class="inspector-actions">
        <button data-move="-1" ${found.index <= 0 ? "disabled" : ""}>上移</button>
        <button data-move="1" ${found.index >= found.list.length - 1 ? "disabled" : ""}>下移</button>
        <button data-duplicate>复制</button>
        <button class="danger" data-delete>删除</button>
        <button class="save-template-action" data-save-selection-template>保存为模板</button>
      </div>`;
  }

  function batchEnableModal() {
    const steps = [];
    function visit(nodes, prefix = "", depth = 0) {
      nodes.forEach((node, index) => {
        const number = prefix ? `${prefix}.${index + 1}` : `${index + 1}`;
        steps.push({ node, number, depth });
        for (const slot of ["children", "then", "else"]) {
          const branch = slot === "then" ? "（条件成立）" : slot === "else" ? "（否则）" : "";
          visit(node[slot] || [], number + branch, depth + 1);
        }
      });
    }
    visit(flow?.nodes || []);
    if (!steps.length) return;
    showModal(`<div class="modal-head"><div><h3>批量设置启用状态</h3><p>勾选启用，取消勾选停用；点击应用后生效。</p></div><button class="modal-close" data-close-modal aria-label="关闭">×</button></div>
      <form id="batch-enable-form"><div class="modal-body settings-body">
        <div class="batch-enable-toolbar"><button type="button" class="secondary-button" data-enable-all="true">全部启用</button><button type="button" class="secondary-button" data-enable-all="false">全部停用</button></div>
        <div class="enabled-steps-list">${steps.map(({ node, number, depth }) => `
          <label class="enabled-step-row" style="padding-inline-start:${12 + Math.min(depth, 6) * 16}px">
            <input type="checkbox" data-enable-id="${esc(node.id)}" aria-label="启用：${esc(nodeTitle(node))}" ${node.enabled === false ? "" : "checked"}>
            <span><strong>${esc(number)} ${esc(nodeTitle(node))}</strong><small>${esc(nodeSummary(node))}</small></span>
          </label>`).join("")}</div>
      </div><div class="modal-actions"><button type="button" class="secondary-button" data-close-modal>取消</button><button type="submit" class="primary-button">应用</button></div></form>`);
    const form = dom.modal.querySelector("#batch-enable-form");
    form.querySelectorAll("[data-enable-all]").forEach(button => button.onclick = () => {
      form.querySelectorAll("[data-enable-id]").forEach(input => input.checked = button.dataset.enableAll === "true");
    });
    form.onsubmit = event => {
      event.preventDefault();
      const changes = [];
      form.querySelectorAll("[data-enable-id]").forEach(input => {
        const found = findNode(input.dataset.enableId);
        if (found && (found.node.enabled !== false) !== input.checked) {
          changes.push({ found, enabled: input.checked });
        }
      });
      if (changes.length) pushFlowUndoSnapshot();
      changes.forEach(({ found, enabled }) => found.node.enabled = enabled);
      closeModal();
      if (changes.length) setDirty(true);
      renderFlowEditor();
    };
  }

  function textField(label, key, value) {
    return `<label class="field"><span>${label}</span><input class="input" data-prop="${key}" value="${esc(value)}"></label>`;
  }

  function numberField(label, key, value, max = null, min = 0, step = null) {
    return `<label class="field"><span>${label}</span><input class="input" type="number" min="${min}"${max == null ? "" : ` max="${max}"`}${step == null ? "" : ` step="${esc(step)}"`} data-prop="${key}" data-number="true" value="${esc(value)}"></label>`;
  }

  function thresholdField(label, key, value) {
    return numberField(label, `${key}Percent`, Math.round((value ?? 0.9) * 100), 100);
  }

  function fieldPair(first, second) {
    return `<div class="field-pair">${first}${second}</div>`;
  }

  function choiceField(label, key, options, selected) {
    return `<div class="field"><span>${label}</span><div class="choice-grid">${options.map(([value, text]) =>
      `<button class="choice${selected === value ? " active" : ""}" data-choice-key="${key}" data-choice-value="${value}">${text}</button>`
    ).join("")}</div></div>`;
  }

  /** 失败后的额外动作：暂停后重试/继续、回到流程开头，或跳到主流程顶层的锚点。 */
  function failureActions() {
    const names = [...new Set((flow?.nodes || [])
      .filter(node => node.type === "anchor" && node.enabled !== false)
      .map(node => String(node.props?.name || "").trim())
      .filter(Boolean))];
    return [["pause_retry", "暂停后重试"], ["pause", "暂停后继续"], ["start", "回流程开头"], ...names.map(name => [`goto:${name}`, `跳转·${name}`])];
  }

  /** 通用失败重试设置，所有动作类步骤共用。 */
  function retryFields(p, gapDefault = 500) {
    return fieldPair(
      numberField("失败重试次数", "retries", p.retries ?? 0, 5),
      numberField("重试间隔 ms", "retryGap", p.retryGap ?? gapDefault)
    );
  }

  function fieldNote(text) {
    return `<p class="panel-sub field-note">${esc(text)}</p>`;
  }

  function conditionFields(p, allowClick = false) {
    const combined = ["all", "any"].includes(p.combine);
    const firstKind = p.conditionKind || "image";
    const secondKind = p.secondKind || "text";
    let html = choiceField("条件组合", "combine", [
      ["single", "单个"], ["all", "全部满足"], ["any", "任一满足"], ["not", "条件不满足"]
    ], p.combine || "single");
    html += choiceField("检测方式", "conditionKind", [["image", "图片存在"], ["text", "文字存在"]], firstKind);
    html += firstKind === "image"
      ? assetField(p.conditionValue, "conditionValue", combined ? "第一项图片" : "条件图片")
      : textField("识别文字", "conditionValue", p.conditionValue || "");
    if (firstKind === "image") {
      html += thresholdField(combined ? "第一项匹配阈值 %" : "匹配阈值 %", "conditionThreshold", p.conditionThreshold);
    }
    if (combined) {
      html += choiceField("第二项", "secondKind", [["image", "图片"], ["text", "文字"]], secondKind);
      html += secondKind === "image"
        ? assetField(p.secondValue, "secondValue", "第二项图片")
        : textField("第二项文字", "secondValue", p.secondValue || "");
      if (secondKind === "image") {
        html += thresholdField("第二项匹配阈值 %", "secondThreshold", p.secondThreshold);
      }
    }
    if (allowClick && !combined && (p.combine || "single") === "single") {
      html += choiceField("命中后点击", "click", [["false", "不点击"], ["true", "点击命中位置"]], p.click ? "true" : "false");
      if (p.click) {
        html += fieldPair(
          numberField("点击偏移 X", "offsetX", p.offsetX || 0, null, -2000),
          numberField("点击偏移 Y", "offsetY", p.offsetY || 0, null, -2000)
        );
        html += fieldNote("发现该条件元素后会先点击它，再执行「如果」分支。正数向右 / 向下偏移，负数向左 / 向上偏移。");
      }
    }
    return html;
  }

  function assetField(asset, key = "asset", label = "图片素材") {
    const ref = String(asset ?? "");
    const name = ref.replace(/^images[\\/]/, "");
    return `<div class="field"><span>${label}</span><div class="asset-box${key === "asset" ? "" : " condition-asset"}">
      ${ref ? `<button class="asset-preview" data-preview-asset="${esc(ref)}" title="查看图片预览">
        <img src="${esc(assetPreviewUrl(ref))}" alt="${esc(name)}">
        <span>点击查看大图</span>
      </button>` : ""}
      <div class="asset-name" title="${esc(name)}">${name ? esc(name) : "未选择图片"}</div>
      <div class="asset-actions">
        <button class="secondary-button" data-select-asset="${key}">从素材选择</button>
        <button class="secondary-button" data-pick-image="${key}">上传图片</button>
        ${ref ? `<button class="secondary-button" data-remove-image="${key}">移除</button>` : ""}
      </div>
    </div></div>`;
  }

  function multiImageFields(props) {
    const images = Array.isArray(props.images) && props.images.length
      ? props.images
      : [{ asset: "", threshold: 0.9 }];
    return `<div class="multi-image-fields">${images.map((image, index) => `
      <div class="multi-image-item">
        <div class="multi-image-head"><strong>图片 ${index + 1}</strong>
          <button type="button" class="text-button danger" data-remove-match-image="${index}" ${images.length <= 1 ? "disabled" : ""}>移除</button>
        </div>
        ${assetField(image?.asset || "", `multiAsset:${index}`, `匹配图片 ${index + 1}`)}
        ${thresholdField("匹配阈值 %", `multiThreshold:${index}`, image?.threshold ?? 0.9)}
      </div>`).join("")}
      <button type="button" class="secondary-button add-match-image" data-add-match-image>＋ 添加图片</button>
    </div>`;
  }

  function openLibrary(target = insertTarget) {
    insertTarget = target;
    if (window.innerWidth > 900) {
      renderFlowEditor();
      toast(`插入位置：${targetLabel(target)}`);
      return;
    }
    showModal(`
      <div class="modal-head">
        <div><h3>添加模块</h3><p>插入到 ${esc(targetLabel(target))}</p></div>
        <button class="modal-close" data-close-modal>×</button>
      </div>
      <div class="modal-body">
        ${renderLibraryViewTabs()}
        <div class="library-modal-grid${libraryView !== "modules" ? " template-modal-grid" : ""}" style="margin-top:12px">${renderLibraryContent()}</div>
        <p class="panel-sub" style="margin-top:12px">按住卡片右侧把手，拖到画布中的插入位置。</p>
      </div>`);
  }

  function addModule(defIndex, targetOverride = null) {
    const definition = catalogFlat[defIndex];
    if (!definition) return null;
    const type = definition[0].split(":")[0];
    const target = { ...(targetOverride || insertTarget) };
    if ((type === "anchor" || type === "onError") && target.parentId) {
      toast("锚点和异常兜底只能放在主流程顶层", true);
      return null;
    }
    if (type === "onError" && (flow.nodes || []).some(item => item.type === "onError")) {
      toast("异常兜底只能添加一个", true);
      return null;
    }
    const node = newNode(definition);
    const list = listAt(target.parentId, target.slot);
    if (!list) return null;
    const index = target.index === Number.MAX_SAFE_INTEGER ? list.length : Math.min(target.index, list.length);
    pushFlowUndoSnapshot();
    list.splice(index, 0, node);
    if (target.parentId) expanded.add(target.parentId);
    expanded.add(node.id);
    selectedId = node.id;
    setDirty(true);
    closeModal();
    renderFlowEditor();
    revealCanvasNode(node.id);
    toast(`已添加「${nodeTitle(node)}」`);
    return node;
  }

  function moveNode(id, target) {
    const found = findNode(id);
    if (!found || containsNode(found.node, target.parentId)) return false;
    if (["anchor", "onError"].includes(found.node.type) && target.parentId) {
      toast("锚点和异常兜底只能放在主流程顶层", true);
      return false;
    }
    let destinationIndex = target.index;
    if (found.parentId === target.parentId && found.slot === target.slot && found.index < destinationIndex) {
      destinationIndex--;
    }
    const destination = listAt(target.parentId, target.slot);
    if (!destination) return false;
    pushFlowUndoSnapshot();
    found.list.splice(found.index, 1);
    destination.splice(Math.max(0, Math.min(destinationIndex, destination.length)), 0, found.node);
    setDirty(true);
    return true;
  }

  /** 就地转换找图类节点类型，保留通用参数并清理旧格式根字段。 */
  function convertImageNode(id, targetType) {
    const found = findNode(id);
    if (!found) return;
    const node = found.node;
    const sourceType = node.type;
    if (!isConvertibleImageType(sourceType) || !isConvertibleImageType(targetType) || sourceType === targetType) return;
    const sourceDef = catalogFlat.find(item => item[0] === sourceType);
    const targetDef = catalogFlat.find(item => item[0] === targetType);
    if (!targetDef) return;
    const src = nodeProperties(node);
    const toFinite = raw => {
      if (raw === null || raw === undefined || raw === "") return null;
      const n = Number(raw);
      return Number.isFinite(n) ? n : null;
    };
    const validThreshold = raw => {
      const n = toFinite(raw);
      return n !== null && n >= 0 && n <= 1 ? n : 0.9;
    };
    const clampInt = (raw, min, max, fallback = 0) => {
      const n = toFinite(raw);
      return n !== null ? Math.min(max, Math.max(min, Math.trunc(n))) : fallback;
    };
    const msToSec = (ms, minSec, maxSec) =>
      Math.min(maxSec, Math.max(minSec, Number((ms / 1000).toFixed(6))));

    let asset = "";
    let threshold = 0.9;
    let collapsedMultiple = false;
    if (sourceType === "multiImage") {
      const images = Array.isArray(src.images) ? src.images : [];
      const picked = images.find(item => item && String(item.asset || "").trim() !== "") || images[0] || null;
      asset = picked?.asset || "";
      threshold = validThreshold(picked?.threshold);
      collapsedMultiple = images.length > 1;
    } else {
      asset = src.asset || "";
      threshold = validThreshold(src.threshold);
    }

    const region = src.region || "";
    const pollMs = sourceType === "imageStreak"
      ? (() => {
          const intervalSec = toFinite(src.intervalSec);
          return intervalSec !== null && intervalSec >= 0.05 ? Math.max(50, Math.round(intervalSec * 1000)) : 300;
        })()
      : (() => {
          const rawPoll = toFinite(src.poll);
          return rawPoll !== null ? Math.max(50, Math.trunc(rawPoll)) : 300;
        })();

    let sourceTimeoutMs = null;
    if (["image", "imageNearCenter", "waitImageAppear", "waitImageGone", "multiImage"].includes(sourceType)) {
      const t = toFinite(src.timeout);
      sourceTimeoutMs = t !== null && Math.trunc(t) > 0 ? Math.trunc(t) : null;
    } else if (sourceType === "waitClick") {
      const t = toFinite(src.timeout);
      sourceTimeoutMs = t !== null && Math.trunc(t) >= 0 ? Math.trunc(t) : null;
    } else if (sourceType === "imageStreak") {
      const t = toFinite(src.timeoutSec);
      sourceTimeoutMs = t !== null && t >= 0 ? Math.round(t * 1000) : null;
    } else if (sourceType === "waitImageAppearGone") {
      const gone = toFinite(src.goneTimeoutSec);
      const appear = toFinite(src.appearTimeoutSec);
      const primary = targetType === "waitImageGone"
        ? (gone !== null && gone > 0 ? gone : appear)
        : appear;
      sourceTimeoutMs = primary !== null && primary > 0 ? Math.round(primary * 1000) : null;
    }

    const hasRetries = Object.prototype.hasOwnProperty.call(src, "retries") && src.retries !== undefined && src.retries !== null;
    const retries = clampInt(src.retries, 0, 5, 0);
    const hasRetryGap = Object.prototype.hasOwnProperty.call(src, "retryGap") && src.retryGap !== undefined && src.retryGap !== null;
    const retryGap = Math.max(50, clampInt(src.retryGap, 50, Number.MAX_SAFE_INTEGER, targetType === "waitClick" ? 300 : 500));

    const onMatch = sourceType === "waitClick"
      ? "click"
      : ["image", "imageNearCenter", "imageStreak", "multiImage"].includes(sourceType)
        ? (src.onMatch === "click" ? "click" : "recognize")
        : "recognize";
    const offsetX = clampInt(src.offsetX, -2000, 2000, 0);
    const offsetY = clampInt(src.offsetY, -2000, 2000, 0);
    const clickFailure = typeof src.failure === "string" && src.failure.trim() ? src.failure : "skip";
    const waitClickFailure = ["stop", "skip", "pause", "pause_retry"].includes(clickFailure) ? clickFailure : "skip";

    const missPlan = ["image", "imageNearCenter", "imageStreak", "waitClick", "multiImage"].includes(sourceType)
      ? (src.onMiss || null)
      : ["waitImageAppear", "waitImageGone"].includes(sourceType)
        ? (src.onTimeout || null)
        : sourceType === "waitImageAppearGone"
          ? ((targetType === "waitImageGone" ? src.onGoneTimeout : src.onAppearTimeout) || null)
          : null;

    const nextProps = newNode(targetDef).props;
    nextProps.region = region;
    if (hasRetries) nextProps.retries = retries;
    if (hasRetryGap) nextProps.retryGap = retryGap;

    if (targetType === "image" || targetType === "imageNearCenter") {
      Object.assign(nextProps, {
        asset, threshold,
        timeout: sourceTimeoutMs !== null && sourceTimeoutMs > 0 ? sourceTimeoutMs : 5000,
        poll: pollMs, onMatch, offsetX, offsetY,
        onMiss: missPlan || "continue", failure: clickFailure
      });
    } else if (targetType === "imageStreak") {
      Object.assign(nextProps, {
        asset, threshold,
        intervalSec: msToSec(pollMs, 0.05, 3600),
        timeoutSec: sourceTimeoutMs === null ? 10 : sourceTimeoutMs === 0 ? 0 : msToSec(sourceTimeoutMs, 0.05, 86400),
        onMatch, offsetX, offsetY,
        onMiss: missPlan || "continue", failure: clickFailure
      });
    } else if (targetType === "waitClick") {
      Object.assign(nextProps, {
        asset, threshold,
        timeout: sourceTimeoutMs !== null ? sourceTimeoutMs : 10000,
        poll: pollMs, offsetX, offsetY,
        onMiss: missPlan || "skip", failure: waitClickFailure
      });
    } else if (targetType === "waitImageAppear" || targetType === "waitImageGone") {
      Object.assign(nextProps, {
        asset, threshold,
        timeout: sourceTimeoutMs !== null && sourceTimeoutMs > 0 ? sourceTimeoutMs : 10000,
        poll: pollMs, onTimeout: missPlan || "skip"
      });
    } else if (targetType === "waitImageAppearGone") {
      nextProps.asset = asset;
      nextProps.threshold = threshold;
      nextProps.poll = pollMs;
      if (sourceType === "waitImageGone") {
        nextProps.appearTimeoutSec = 5;
        nextProps.goneTimeoutSec = sourceTimeoutMs !== null && sourceTimeoutMs > 0 ? msToSec(sourceTimeoutMs, 0, 86400) : 30;
        nextProps.onAppearTimeout = "skip";
        nextProps.onGoneTimeout = missPlan || "skip";
      } else {
        nextProps.appearTimeoutSec = sourceTimeoutMs !== null && sourceTimeoutMs > 0 ? msToSec(sourceTimeoutMs, 0.05, 86400) : 5;
        nextProps.goneTimeoutSec = 30;
        nextProps.onAppearTimeout = missPlan || "skip";
        nextProps.onGoneTimeout = "skip";
      }
    } else if (targetType === "multiImage") {
      Object.assign(nextProps, {
        images: [{ asset, threshold }],
        matchMode: "any",
        timeout: sourceTimeoutMs !== null && sourceTimeoutMs > 0 ? sourceTimeoutMs : 5000,
        poll: pollMs, onMatch, offsetX, offsetY,
        onMiss: missPlan || "continue", failure: clickFailure
      });
    }

    pushFlowUndoSnapshot();
    for (const key of convertibleImagePropKeys) delete node[key];
    const currentTitle = String(node.title || "").trim();
    if (!currentTitle || currentTitle === sourceType || currentTitle === sourceDef?.[1]) {
      node.title = targetDef[1];
    }
    node.type = targetType;
    node.props = nextProps;
    setDirty(true);
    renderFlowEditor();
    toast(collapsedMultiple && targetType !== "multiImage"
      ? `已转换为「${targetDef[1]}」（已保留第 1 张图片）`
      : `已转换为「${targetDef[1]}」`);
  }

  function duplicateNode(id) {
    const found = findNode(id);
    if (!found) return;
    const copy = deepCopyWithIds(found.node);
    pushFlowUndoSnapshot();
    found.list.splice(found.index + 1, 0, copy);
    selectedId = copy.id;
    expanded.add(copy.id);
    setDirty(true);
    renderFlowEditor();
  }

  function deleteSelectedNode() {
    const found = findNode(selectedId);
    if (!found) return false;
    pushFlowUndoSnapshot();
    found.list.splice(found.index, 1);
    selectedId = null;
    setDirty(true);
    renderFlowEditor();
    return true;
  }

  function deepCopyWithIds(node) {
    return {
      ...JSON.parse(JSON.stringify(node)),
      id: uid(),
      children: node.children?.map(deepCopyWithIds),
      then: node.then?.map(deepCopyWithIds),
      else: node.else?.map(deepCopyWithIds)
    };
  }

  async function loadTemplates() {
    try {
      const result = await api("/api/flow-templates");
      templates = result.templates || [];
      templatesError = "";
      renderTemplateList();
    } catch (error) {
      templatesError = error.message;
      throw error;
    }
  }

  function renderTemplateList() {
    const query = dom.templateSearch.value.trim().toLowerCase();
    const filtered = templates.filter(entry => entry.name.toLowerCase().includes(query) || entry.description.toLowerCase().includes(query));
    dom.templateList.innerHTML = filtered.length ? filtered.map(entry => `
      <button class="task-item${current?.templateId === entry.id ? " active" : ""}" data-manage-template="${esc(entry.id)}"><span class="task-line"><span class="task-name">${esc(entry.name)}</span></span><span class="template-desc">${esc(entry.description || (entry.nodeCount ? `${entry.nodeCount} 个模块` : "空模板，点击编辑"))}</span></button>`).join("")
      : `<div class="inspector-empty">${query ? "没有匹配的模板" : "暂无模板，点击＋创建"}</div>`;
  }

  async function loadSnippets() {
    try {
      const result = await api("/api/flow-snippets");
      snippets = result.snippets || [];
      snippetsError = "";
    } catch (error) {
      snippetsError = error.message;
      throw error;
    }
  }

  function renderLibraryViewTabs() {
    return `<div class="segmented library-view-tabs"><button data-library-view="modules" class="${libraryView === "modules" ? "active" : ""}">基础模块</button><button data-library-view="templates" class="${libraryView === "templates" ? "active" : ""}">常用模板</button><button data-library-view="snippets" class="${libraryView === "snippets" ? "active" : ""}">代码片段</button></div>`;
  }

  function renderLibraryContent() {
    if (libraryView === "templates") return renderTemplateCards();
    if (libraryView === "snippets") return renderSnippetCards();
    return `${renderCategoryTabs()}<div class="library-grid">${renderLibraryCards(category)}</div>`;
  }

  function renderTemplateCards() {
    if (templatesError) return `<div class="inspector-empty">${esc(templatesError)}<button class="secondary-button" data-refresh-templates>重试</button></div>`;
    if (!templates.length) return '<p class="template-empty">把常用步骤保存为模板，下次可拖拽使用。选中步骤后，也可在右侧点「保存为模板」。</p>';
    return `<div class="template-cards">${templates.map(entry => `
      <div class="library-card template-card" data-template-card="${esc(entry.id)}" ${entry.nodeCount ? "" : 'aria-disabled="true"'}>
        <div class="library-card-button">
          <strong>${esc(entry.name)}</strong><small>${esc(entry.description || (entry.nodeCount ? `${entry.nodeCount} 个模块` : "空模板，请在模板管理中编辑"))}</small>
        </div>
        ${entry.nodeCount ? `<span class="library-drag" data-template-drag="${esc(entry.id)}" title="拖入流程" aria-label="拖入 ${esc(entry.name)}">⠿</span>` : ""}
      </div>`).join("")}</div>`;
  }

  /** 录制保存的代码片段库：卡片只拖拽插入，删除按钮单独处理。 */
  function renderSnippetCards() {
    if (snippetsError) return `<div class="inspector-empty">${esc(snippetsError)}<button class="secondary-button" data-refresh-snippets>重试</button></div>`;
    if (!snippets.length) return '<p class="template-empty">录制完成时选择「保存为代码片段」，之后可在这里拖入当前流程。</p>';
    return `<div class="template-cards">${snippets.map(entry => `
      <div class="library-card template-card snippet-card" data-snippet-card="${esc(entry.id)}" ${entry.nodeCount ? "" : 'aria-disabled="true"'}>
        <div class="library-card-button">
          <strong>${esc(entry.name)}</strong><small>${esc(entry.description || (entry.nodeCount ? `${entry.nodeCount} 个步骤` : "空代码片段"))}</small>
        </div>
        <div class="template-card-actions">
          <button type="button" data-delete-snippet="${esc(entry.id)}">删除</button>
        </div>
        ${entry.nodeCount ? `<span class="library-drag" data-snippet-drag="${esc(entry.id)}" title="拖入流程" aria-label="拖入 ${esc(entry.name)}">⠿</span>` : ""}
      </div>`).join("")}</div>`;
  }

  function refreshLibraryView() {
    renderTemplateList();
    if (location.hash === "#templates") {
      if (current?.templateId && mode === "flow") renderFlowEditor();
      return;
    }
    if (!dom.modal.hidden && dom.modal.querySelector(".library-modal-grid")) openLibrary(insertTarget);
    else if (mode === "flow") renderFlowEditor();
  }

  function templateModal(entry = null, nodes = null) {
    const snapshot = nodes ? JSON.parse(JSON.stringify(nodes)) : [];
    const suggested = snapshot.length === 1 ? nodeTitle(snapshot[0]) : snapshot.length ? current.name : "";
    showModal(`<div class="modal-head"><div><h3>${entry ? "模板设置" : snapshot.length ? "保存为模板" : "新建模板"}</h3><p>${entry ? esc(entry.name) : "模板保存在手机端，所有任务均可使用"}</p></div><button class="modal-close" data-close-modal aria-label="关闭">×</button></div>
      <form id="template-form"><div class="modal-body settings-body">
        <label class="field"><span>模板名称</span><input class="input" name="name" required maxlength="50" value="${esc(entry?.name || suggested)}" placeholder="例如：关闭弹窗后返回"></label>
        ${entry || snapshot.length ? `<label class="field"><span>说明</span><textarea class="input" name="description" rows="3" maxlength="1000" placeholder="描述这个模板的用途">${esc(entry?.description || "")}</textarea></label>` : ""}
      </div><div class="modal-actions settings-actions">
        ${entry ? '<button class="secondary-button danger" type="button" id="delete-template">删除模板</button>' : ""}
        <button class="secondary-button" type="button" data-close-modal>取消</button><button class="primary-button" type="submit">${entry ? "保存设置" : snapshot.length ? "保存模板" : "创建"}</button>
      </div></form>`);
    const form = dom.modal.querySelector("form");
    form.onsubmit = event => {
      event.preventDefault();
      const name = form.elements.namedItem("name").value.trim();
      if (!name) return toast("请输入模板名称", true);
      const description = form.elements.namedItem("description")?.value.trim() || "";
      if (!entry && !snapshot.length && current?.templateId && !confirmDiscard()) return;
      perform(async () => {
        const result = await api(entry ? `/api/flow-templates/${encodeURIComponent(entry.id)}` : "/api/flow-templates", {
          method: entry ? "PUT" : "POST", headers: entry ? { "If-Match": String(entry.revision) } : {},
          body: JSON.stringify({ name, description, ...(entry ? {} : {
            source: JSON.stringify({ schemaVersion: 1, nodes: snapshot }),
            sourceTask: current?.templateId ? undefined : current?.name,
            sourceTemplate: current?.templateId
          }) })
        });
        closeModal();
        await loadTemplates();
        if (location.hash !== "#templates") libraryView = "templates";
        if (entry && current?.templateId === entry.id) {
          Object.assign(current, { name, description, revision: result.template.revision });
          renderEditor();
        } else if (!entry && !snapshot.length) {
          dom.templateSearch.value = "";
          await activateTemplateEditor(result.template.id);
        } else refreshLibraryView();
        toast(entry ? "模板设置已保存" : snapshot.length ? "模板已保存" : "模板已创建，可直接编辑");
      });
    };
    if (entry) form.querySelector("#delete-template").onclick = () => {
      if (!confirm(`删除模板「${entry.name}」？已插入任务中的步骤会保留。`)) return;
      perform(async () => {
        await api(`/api/flow-templates/${encodeURIComponent(entry.id)}`, { method: "DELETE", headers: { "If-Match": String(entry.revision) } });
        closeModal();
        await loadTemplates();
        if (current?.templateId === entry.id) restoreTaskEditor();
        else refreshLibraryView();
        toast("模板已删除");
      });
    };
    form.elements.namedItem("name").focus();
  }

  async function activateTemplateEditor(id) {
    const document = await api(`/api/flow-templates/${encodeURIComponent(id)}`);
    const nextFlow = JSON.parse(document.source);
    if (!templateReturnState) templateReturnState = {
      current, flow, mode, assets, assetsError, assetView, imageHistory, historyError, assetRevision,
      selectedId, insertTarget: { ...insertTarget }, expanded: [...expanded], canvasView: { ...canvasView }, dirtyModes: [...dirtyModes]
    };
    current = document;
    flow = nextFlow;
    resetFlowHistory();
    mode = "flow";
    assets = imageHistory = null;
    assetsError = historyError = "";
    assetView = "current";
    assetRevision = 0;
    selectedId = null;
    insertTarget = { parentId: null, slot: "children", index: Number.MAX_SAFE_INTEGER };
    expanded.clear();
    nextFlow.nodes.forEach(node => expanded.add(node.id));
    dirtyModes.clear();
    Object.assign(canvasView, { x: 0, y: 32, zoom: 1 });
    libraryView = "modules";
    closeModal();
    dom.templateEditorHost.appendChild(dom.editor);
    dom.editor.hidden = false;
    dom.templateEmpty.hidden = true;
    dom.templateRail.classList.remove("open");
    if (location.hash !== "#templates") location.hash = "templates";
    renderEditor();
    renderTemplateList();
  }

  function restoreTaskEditor() {
    const state = templateReturnState;
    if (!state) return;
    templateReturnState = null;
    current = state.current;
    flow = state.flow;
    resetFlowHistory();
    mode = state.mode;
    assets = state.assets;
    assetsError = state.assetsError;
    assetView = state.assetView;
    imageHistory = state.imageHistory;
    historyError = state.historyError;
    assetRevision = state.assetRevision;
    selectedId = state.selectedId;
    insertTarget = state.insertTarget;
    dirtyModes.clear();
    state.dirtyModes.forEach(value => dirtyModes.add(value));
    expanded.clear();
    state.expanded.forEach(value => expanded.add(value));
    Object.assign(canvasView, state.canvasView);
    libraryView = "templates";
    pendingImageNode = null;
    dom.taskEditorHost.appendChild(dom.editor);
    dom.templateEmpty.hidden = false;
    dom.editor.hidden = !current;
    dom.empty.hidden = Boolean(current);
    if (current) renderEditor();
    else dom.content.innerHTML = "";
    renderTaskList();
    renderTemplateList();
  }

  async function insertSnippet(id, targetOverride = null) {
    const entry = snippets.find(item => item.id === id);
    if (!entry || !entry.nodeCount || !flow || mode !== "flow") return;
    const target = { ...(targetOverride || insertTarget) };
    if (!listAt(target.parentId, target.slot)) return;
    await perform(async () => {
      const result = await api(`/api/flow-snippets/${encodeURIComponent(id)}/insert`, {
        method: "POST", headers: current.templateId ? { "If-Match": String(current.revision) } : {},
        body: JSON.stringify({ targetTask: current.templateId ? undefined : current.name, targetTemplate: current.templateId })
      });
      const nodes = result.document.nodes.map(deepCopyWithIds);
      if (!nodes.length) return toast("代码片段中没有可插入的步骤");
      const list = listAt(target.parentId, target.slot);
      if (!list) throw new Error("插入位置已变化，请重试");
      pushFlowUndoSnapshot();
      list.splice(Math.min(target.index, list.length), 0, ...nodes);
      if (target.parentId) expanded.add(target.parentId);
      // 展开新插入的顺序组及其中步骤，便于直接在画布查看；插入后不自动打开步骤参数编辑。
      nodes.forEach(node => {
        expanded.add(node.id);
        (node.children || []).forEach(child => expanded.add(child.id));
      });
      selectedId = null;
      // 片段素材已复制到当前任务/模板，清空缓存后缩略图会重新读取新素材。
      assets = null;
      setDirty(true);
      closeModal();
      renderFlowEditor();
      revealCanvasNode(nodes[0].id);
      toast(`已插入代码片段「${entry.name}」`);
    });
  }

  async function insertTemplate(id, targetOverride = null) {
    const entry = templates.find(item => item.id === id);
    if (!entry || !entry.nodeCount || !flow || mode !== "flow") return;
    const target = { ...(targetOverride || insertTarget) };
    if (!listAt(target.parentId, target.slot)) return;
    await perform(async () => {
      const result = await api(`/api/flow-templates/${encodeURIComponent(id)}/insert`, {
        method: "POST", headers: current.templateId ? { "If-Match": String(current.revision) } : {},
        body: JSON.stringify({ targetTask: current.templateId ? undefined : current.name, targetTemplate: current.templateId })
      });
      const nodes = result.document.nodes.map(deepCopyWithIds);
      if (!nodes.length) return toast("模板中没有可插入的步骤");
      const list = listAt(target.parentId, target.slot);
      if (!list) throw new Error("插入位置已变化，请重试");
      pushFlowUndoSnapshot();
      list.splice(Math.min(target.index, list.length), 0, ...nodes);
      if (target.parentId) expanded.add(target.parentId);
      nodes.forEach(node => expanded.add(node.id));
      selectedId = nodes[0].id;
      assets = null;
      setDirty(true);
      closeModal();
      renderFlowEditor();
      revealCanvasNode(nodes[0].id);
      toast(`已插入模板「${entry.name}」`);
    });
  }

  async function saveCurrent() {
    if (!current || !dirtyModes.has(mode)) return;
    if (mode === "script" && dirtyModes.has("flow") &&
        !confirm("保存脚本会转换任务类型，并放弃未保存的流程修改。确定保存吗？")) return;
    await perform(async () => {
      if (mode === "script") {
        await api(`${taskPath()}/script`, {
          method: "PUT",
          body: JSON.stringify({ source: current.editorSource ?? current.source })
        });
        current.type = "script";
        current.source = current.editorSource ?? current.source;
        current.scriptSource = null;
        flow = null;
        dirtyModes.delete("flow");
      } else if (mode === "flow" && flow) {
        flow.schemaVersion = 1;
        flow.globalCount = current.globalCount;
        const result = await api(`${taskPath()}/flow`, {
          method: "PUT",
          body: JSON.stringify(flow)
        });
        if (result.template) current.revision = result.template.revision;
        current.source = JSON.stringify(flow);
        current.scriptSource = result.scriptSource;
        markFlowSaved();
        if (!dirtyModes.has("script")) current.editorSource = null;
      } else {
        throw new Error("当前页面没有可保存的编辑内容");
      }
      setDirty(false);
      renderEditor();
      toast("已保存");
      await loadTasks();
    });
  }

  async function showCodePreview() {
    try {
      if (mode === "flow" && flow) {
        const result = await api(`${taskPath()}/validate`, {
          method: "POST",
          body: JSON.stringify(flow)
        });
        if (!result.ok) throw new Error(result.error || "流程校验失败");
        showCodeModal(result.code);
      } else if (current.type === "flow" && mode === "script") {
        showCodeModal(current.editorSource ?? current.scriptSource ?? current.source);
      } else if (current.type === "flow") {
        const result = await api(`${taskPath()}/validate`, {
          method: "POST",
          body: JSON.stringify(flow)
        });
        if (!result.ok) throw new Error(result.error || "流程校验失败");
        showCodeModal(result.code);
      } else {
        showCodeModal(current.editorSource ?? current.source);
      }
    } catch (error) {
      toast(error.message, true);
    }
  }

  function showCodeModal(code) {
    showModal(`
      <div class="modal-head">
        <div><h3>代码预览</h3><p>task.js · 只读</p></div>
        <button class="modal-close" data-close-modal>×</button>
      </div>
      <div class="modal-body"><pre class="code-preview">${esc(code)}</pre></div>`, true);
  }

  function showModal(html, wide = false) {
    dom.modal.hidden = false;
    dom.modal.innerHTML = `<div class="modal${wide ? " wide" : ""}">${html}</div>`;
  }

  function closeModal() {
    dom.modal.hidden = true;
    dom.modal.innerHTML = "";
  }

  // 弹窗和独立页面共用发布授权，离开任务编辑页时保留已打开的任务。
  function openMarketPublisher(onAuthorized, newRelease = false) {
    if (!onAuthorized && (!current || current.templateId)) return;
    if (!onAuthorized && dirtyModes.size) return toast("请先保存任务修改，再发布到市场", true);
    return window.openMarketPublisher({
      task: onAuthorized ? null : { ...current }, api, esc, showModal, root: dom.modal, onAuthorized, newRelease,
      onHistory: () => {
        closeModal();
        location.hash = "market-history";
      }
    });
  }

  function taskSettingsModal() {
    showModal(`
      <div class="modal-head">
        <div><h3>任务设置</h3><p>${esc(current.name)}</p></div>
        <button class="modal-close" data-close-modal aria-label="关闭">×</button>
      </div>
      <form id="task-settings-form">
        <div class="modal-body settings-body">
          <label class="field"><span>任务名称</span><input class="input" name="name" required maxlength="50" value="${esc(current.name)}"></label>
          <label class="field"><span>描述</span><textarea class="input" name="description" rows="3">${esc(current.description)}</textarea></label>
          <label class="field"><span>目标应用包名</span><input class="input" name="target" placeholder="例如：com.example.app" value="${esc(current.target)}"></label>
          <div class="field-pair">
            <label class="field"><span>整任务运行方式</span><select class="input" name="loopMode">
              <option value="count">按次数</option><option value="duration">按时长</option><option value="untilStopped">直到手动停止</option>
            </select></label>
            <label class="field" data-loop-field="count"><span>执行次数</span><input class="input" name="globalCount" type="number" min="1" max="2147483647" required value="${current.globalCount}"></label>
            <label class="field" data-loop-field="duration"><span>运行时长（秒）</span><input class="input" name="durationSec" type="number" min="1" max="2147483647" required value="${current.durationSec}"></label>
          </div>
          <label class="field"><span>每轮间隔（秒）</span><input class="input" name="intervalSec" type="number" min="0" max="2147483647" required value="${current.intervalSec}"></label>
          <div class="field-pair">
            <label class="field"><span>设计宽度</span><input class="input" name="designWidth" type="number" min="1" max="2147483647" placeholder="未设置" value="${current.designWidth || ""}"></label>
            <label class="field"><span>设计高度</span><input class="input" name="designHeight" type="number" min="1" max="2147483647" placeholder="未设置" value="${current.designHeight || ""}"></label>
          </div>
          <p class="settings-hint">设计尺寸用于坐标缩放，宽度和高度可同时留空。</p>
        </div>
        <div class="modal-actions settings-actions">
          <button class="secondary-button danger" type="button" id="delete-task">删除任务</button>
          <button class="secondary-button" type="button" id="copy-task">复制任务</button>
          <button class="secondary-button" type="button" data-close-modal>取消</button>
          <button class="primary-button" type="submit">保存设置</button>
        </div>
      </form>`);
    const form = dom.modal.querySelector("form");
    const field = name => form.elements.namedItem(name);
    field("loopMode").value = current.loopMode;
    function showLoopField() {
      form.querySelectorAll("[data-loop-field]").forEach(label => {
        const visible = label.dataset.loopField === field("loopMode").value;
        label.hidden = !visible;
        label.querySelector("input").disabled = !visible;
      });
    }
    field("loopMode").onchange = showLoopField;
    showLoopField();
    dom.modal.querySelector("#copy-task").onclick = copyTaskModal;
    form.onsubmit = event => {
      event.preventDefault();
      if (!field("name").value.trim()) return toast("请输入任务名称", true);
      const settings = Object.fromEntries(new FormData(form));
      for (const key of ["globalCount", "durationSec", "intervalSec", "designWidth", "designHeight"]) {
        settings[key] = key in settings ? Number(settings[key]) : current[key];
      }
      if (Boolean(settings.designWidth) !== Boolean(settings.designHeight)) {
        return toast("请同时填写设计宽度和高度", true);
      }
      perform(async () => {
        const result = await api(taskPath(), { method: "PUT", body: JSON.stringify(settings) });
        const renamed = result.name !== current.name;
        if (renamed && dom.search.value) dom.search.value = "";
        Object.assign(current, result);
        closeModal();
        renderEditor();
        toast(renamed ? "已重命名并保存设置" : "任务设置已保存");
        await loadTasks();
      });
    };
    dom.modal.querySelector("#delete-task").onclick = () => {
      if (!confirm(`删除「${current.name}」？脚本、流程、素材和定时设置将一并移除，无法恢复。`)) return;
      perform(async () => {
        await api(taskPath(), { method: "DELETE" });
        closeModal();
        current = flow = assets = null;
        dirtyModes.clear();
        dom.editor.hidden = true;
        dom.empty.hidden = false;
        toast("任务已删除");
        await loadTasks();
      });
    };
  }

  function copyTaskModal() {
    if (!current || current.templateId) return;
    if (dirtyModes.size) return toast("请先保存任务修改，再复制任务", true);
    const sourceName = current.name;
    let number = 1;
    let name;
    do {
      const suffix = number === 1 ? " 副本" : ` 副本 ${number}`;
      name = sourceName.slice(0, 50 - suffix.length).replace(/[\uD800-\uDBFF]$/, "") + suffix;
      number++;
    } while (tasks.some(task => task.name === name));
    showModal(`
      <div class="modal-head"><div><h3>复制任务</h3><p>${esc(sourceName)}</p></div><button class="modal-close" data-close-modal aria-label="关闭">×</button></div>
      <form id="copy-task-form"><div class="modal-body settings-body">
        <label class="field"><span>新任务名称</span><input class="input" name="name" required maxlength="50" value="${esc(name)}"></label>
        <p class="settings-hint">复制已保存的脚本或流程、素材和任务配置。副本可独立编辑，分组、定时和运行记录独立设置。</p>
      </div><div class="modal-actions"><button class="secondary-button" type="button" data-close-modal>取消</button><button class="primary-button" type="submit">创建副本</button></div></form>`);
    const form = dom.modal.querySelector("#copy-task-form");
    const input = form.elements.namedItem("name");
    form.onsubmit = async event => {
      event.preventDefault();
      const newName = input.value.trim();
      if (!newName || newName.length > 50 || newName === "." || newName === ".." || /[/\\\x00-\x1f\x7f]/.test(newName)) {
        return toast("任务名称不合法", true);
      }
      if (tasks.some(task => task.name === newName)) return toast("该任务名称已存在", true);
      const submit = form.querySelector('[type="submit"]');
      submit.textContent = "正在复制…";
      let copiedName = null;
      await perform(async () => {
        const result = await api(`${taskPath(sourceName)}/copy`, { method: "POST", body: JSON.stringify({ name: newName }) });
        closeModal();
        dom.search.value = "";
        await loadTasks();
        copiedName = result.name;
      });
      if (form.isConnected) submit.textContent = "创建副本";
      if (copiedName) {
        await openTask(copiedName);
        toast(`已复制为「${copiedName}」`);
      }
    };
    input.focus();
    input.select();
  }

  function assetDetails(asset) {
    const size = asset.size >= 1024 * 1024 ? `${(asset.size / (1024 * 1024)).toFixed(1)} MB`
      : asset.size >= 1024 ? `${(asset.size / 1024).toFixed(1)} KB` : `${asset.size} B`;
    return asset.width > 0 && asset.height > 0 ? `${asset.width} × ${asset.height} · ${size}` : size;
  }

  function renderAssets() {
    const historyView = assetView === "history";
    dom.content.innerHTML = `
      <section class="assets-workspace">
        <div class="assets-header">
          <div><h3>${historyView ? "历史素材" : "任务素材"}</h3>
            <p>${historyView ? "查看裁剪前保留的原图" : assets ? `${assets.length} 张图片` : ""}</p>
          </div>
          ${historyView ? "" : '<button class="primary-button" data-upload-assets>上传图片</button>'}
        </div>
        <div class="assets-tabs" role="group" aria-label="素材分类">
          <button class="choice ${historyView ? "" : "active"}" data-asset-view="current" aria-pressed="${!historyView}">当前素材</button>
          <button class="choice ${historyView ? "active" : ""}" data-asset-view="history" aria-pressed="${historyView}">历史素材</button>
        </div>
        ${historyView ? renderHistory() : renderAssetGrid()}
      </section>`;
  }

  function renderAssetGrid() {
    return `
        ${assetsError ? `<div class="assets-empty"><p>${esc(assetsError)}</p><button class="secondary-button" data-reload-assets>重试</button></div>`
        : !assets ? '<div class="assets-empty" role="status">正在加载素材…</div>'
        : !assets.length ? '<div class="assets-empty">还没有素材。上传图片后即可在流程中使用。</div>'
        : `<div class="assets-grid">${assets.map(asset => `
            <article class="asset-card">
              <button class="asset-card-preview" data-preview-asset="${esc(asset.name)}" aria-label="预览 ${esc(asset.name)}">
                <img src="${esc(assetPreviewUrl(asset.name, asset.version))}" alt="${esc(asset.name)}" loading="lazy">
              </button>
              <div class="asset-card-info">
                <strong>${esc(asset.name)}</strong><p>${assetDetails(asset)}</p>
                <div class="asset-card-actions">
                  <button class="secondary-button" data-crop-asset="${esc(asset.name)}">裁剪</button>
                  <button class="secondary-button" data-rename-asset="${esc(asset.name)}">重命名</button>
                  <a class="secondary-button" href="${esc(assetPreviewUrl(asset.name, asset.version))}" download="${esc(asset.name)}">下载</a>
                  <button class="secondary-button danger" data-delete-asset="${esc(asset.name)}">删除</button>
                </div>
              </div>
            </article>`).join("")}</div>`}`;
  }

  function renderHistory() {
    if (historyError) return `<div class="assets-empty"><p>${esc(historyError)}</p><button class="secondary-button" data-reload-assets>重试</button></div>`;
    if (!imageHistory) return '<div class="assets-empty" role="status">正在加载历史素材…</div>';
    if (!imageHistory.length) return '<div class="assets-empty">暂无历史素材。裁剪前的原图会保存在这里。</div>';
    return `<div class="history-list">
      ${imageHistory.map(entry => `
        <div class="history-entry">
          <button class="history-thumb" data-preview-history="${esc(entry.id)}" aria-label="预览 ${esc(entry.name)}" title="查看原图">
            <img src="${esc(historyAssetUrl(entry.id))}" alt="" loading="lazy">
          </button>
          <div class="history-info"><strong>${esc(entry.name)}</strong><p>${esc(entry.archivedAt)}</p></div>
          <button class="secondary-button" data-restore-asset="${esc(entry.id)}">移回素材</button>
        </div>`).join("")}
    </div>`;
  }

  async function loadImageHistory() {
    try {
      const result = await api(`${taskPath()}/image-history`);
      imageHistory = result.entries || [];
      historyError = "";
    } catch (error) {
      imageHistory = null;
      historyError = error.message;
    }
    if (mode === "assets" && assetView === "history") renderAssets();
  }

  function refreshAssetView() {
    return assetView === "history" ? loadImageHistory() : loadAssets();
  }

  function restoreAsset(id) {
    const entry = imageHistory?.find(item => item.id === id);
    if (!entry || !confirm(`移回「${entry.name}」？如果当前素材中有同名图片，将直接覆盖。`)) return;
    perform(async () => {
      const result = await api(`${historyAssetUrl(id)}/restore`, { method: "POST" });
      closeModal();
      assetRevision++;
      await Promise.all([loadAssets(), loadImageHistory(), loadTasks()]);
      toast(`已移回 ${result.name}`);
    });
  }

  function openCrop(name) {
    perform(async () => {
      const path = `${assetUrl(name)}/crop`;
      const response = await fetch(path);
      if (!response.ok) {
        const failure = await response.json().catch(() => ({}));
        throw new Error(failure.error || "无法读取裁剪预览");
      }
      const width = Number(response.headers.get("X-Image-Width"));
      const height = Number(response.headers.get("X-Image-Height"));
      const version = response.headers.get("X-Image-Version");
      if (!(width > 0 && height > 0 && version)) throw new Error("无法读取原图尺寸");
      const url = URL.createObjectURL(await response.blob());
      const image = new Image();
      image.alt = name;
      image.draggable = false;
      image.src = url;
      try {
        await image.decode();
        cropModal(name, path, image, width, height, version);
      } finally {
        URL.revokeObjectURL(url);
      }
    });
  }

  function cropModal(name, path, image, width, height, version) {
    showModal(`
      <div class="modal-head">
        <div><h3>裁剪图片</h3><p>${esc(name)} · ${width} × ${height} px</p></div>
        <button class="modal-close" data-close-modal aria-label="关闭">×</button>
      </div>
      <form class="crop-form">
        <div class="modal-body crop-body">
          <p>在图上拖动框选。拖动选区可移动，拖动四角可调整大小。</p>
          <div class="crop-board">
            <div class="crop-stage">
              <div class="crop-selection" hidden>
                ${["nw", "ne", "sw", "se"].map(corner => `<span class="crop-handle" data-corner="${corner}"></span>`).join("")}
              </div>
            </div>
          </div>
          <div class="crop-controls">
            <div class="crop-fields">
              ${[["x", "X", 0, width - 1], ["y", "Y", 0, height - 1], ["w", "宽度", 1, width], ["h", "高度", 1, height]].map(([key, label, min, max]) =>
                `<label class="field"><span>${label}</span><input class="input" name="${key}" type="number" min="${min}" max="${max}" step="1" placeholder="—"></label>`).join("")}
            </div>
            <div class="crop-tools">
              <button type="button" class="secondary-button" data-crop-reset>重选</button>
              <button type="button" class="secondary-button" data-crop-all>全选</button>
            </div>
          </div>
          <p>保存后替换当前图片，原图移入历史素材，脚本引用的文件名不变。</p>
        </div>
        <div class="modal-actions">
          <button type="button" class="secondary-button" data-close-modal>取消</button>
          <button type="submit" class="primary-button" disabled>保存裁剪</button>
        </div>
      </form>`, true);
    const form = dom.modal.querySelector(".crop-form");
    const stage = form.querySelector(".crop-stage");
    const outline = stage.querySelector(".crop-selection");
    const save = form.querySelector('[type="submit"]');
    const inputs = ["x", "y", "w", "h"].map(key => form.elements.namedItem(key));
    const previewWidth = Math.max(width, Math.min(440, Math.max(160, width * 8)));
    stage.style.setProperty("--crop-width", `${previewWidth}px`);
    stage.style.setProperty("--crop-ratio", String(width / height));
    stage.style.aspectRatio = `${width} / ${height}`;
    if (width < 180 && height < 180) stage.classList.add("crop-pixelated");
    stage.prepend(image);

    let region = null;
    let gesture = null;
    const clamp = (value, max) => Math.max(0, Math.min(value, max));
    function setRegion(next, updateFields = true) {
      region = next;
      outline.hidden = !region;
      save.disabled = !region;
      if (region) {
        const { left, top, right, bottom } = region;
        outline.style.left = `${100 * left / width}%`;
        outline.style.top = `${100 * top / height}%`;
        outline.style.width = `${100 * (right - left) / width}%`;
        outline.style.height = `${100 * (bottom - top) / height}%`;
      }
      if (updateFields) {
        const values = region ? [region.left, region.top, region.right - region.left, region.bottom - region.top] : ["", "", "", ""];
        inputs.forEach((input, index) => input.value = values[index]);
      }
    }
    function point(event) {
      const bounds = stage.getBoundingClientRect();
      return {
        x: Math.round((event.clientX - bounds.left) * width / bounds.width),
        y: Math.round((event.clientY - bounds.top) * height / bounds.height)
      };
    }
    function drawBetween(x1, y1, x2, y2) {
      if (x1 === x2 || y1 === y2) return setRegion(null);
      setRegion({ left: Math.min(x1, x2), top: Math.min(y1, y2), right: Math.max(x1, x2), bottom: Math.max(y1, y2) });
    }
    stage.onpointerdown = event => {
      if (busy || gesture || !event.isPrimary || event.button !== 0) return;
      const start = point(event);
      const corner = event.target.closest(".crop-handle")?.dataset.corner;
      const moving = !corner && event.target === outline;
      gesture = { id: event.pointerId, start, initial: region, corner, moving, changed: false };
      stage.setPointerCapture(event.pointerId);
      event.preventDefault();
    };
    function updateGesture(event) {
      if (gesture?.id !== event.pointerId) return;
      const { start, initial, corner, moving } = gesture;
      const { x, y } = point(event);
      if (!gesture.changed && x === start.x && y === start.y) return;
      gesture.changed = true;
      if (moving && initial) {
        const w = initial.right - initial.left, h = initial.bottom - initial.top;
        const left = clamp(initial.left + x - start.x, width - w);
        const top = clamp(initial.top + y - start.y, height - h);
        setRegion({ left, top, right: left + w, bottom: top + h });
      } else if (corner && initial) {
        const west = corner.endsWith("w"), north = corner.startsWith("n");
        const edgeX = (west ? initial.left : initial.right) + x - start.x;
        const edgeY = (north ? initial.top : initial.bottom) + y - start.y;
        setRegion({
          left: west ? clamp(edgeX, initial.right - 1) : initial.left,
          right: west ? initial.right : Math.max(initial.left + 1, clamp(edgeX, width)),
          top: north ? clamp(edgeY, initial.bottom - 1) : initial.top,
          bottom: north ? initial.bottom : Math.max(initial.top + 1, clamp(edgeY, height))
        });
      } else {
        drawBetween(clamp(start.x, width), clamp(start.y, height), clamp(x, width), clamp(y, height));
      }
    }
    stage.onpointermove = updateGesture;
    stage.onpointerup = event => {
      updateGesture(event);
      if (gesture?.id === event.pointerId) gesture = null;
    };
    stage.onlostpointercapture = event => {
      if (gesture?.id !== event.pointerId) return;
      setRegion(gesture.initial);
      gesture = null;
    };
    for (const input of inputs) input.oninput = () => {
      const [x, y, w, h] = inputs.map(field => field.valueAsNumber);
      const valid = [x, y, w, h].every(Number.isInteger) && x >= 0 && y >= 0 &&
        w > 0 && h > 0 && x + w <= width && y + h <= height;
      setRegion(valid ? { left: x, top: y, right: x + w, bottom: y + h } : null, false);
    };
    form.querySelector("[data-crop-all]").onclick = () => setRegion({ left: 0, top: 0, right: width, bottom: height });
    form.querySelector("[data-crop-reset]").onclick = () => setRegion(null);
    form.onsubmit = event => {
      event.preventDefault();
      if (!region) return;
      perform(async () => {
        await api(path, { method: "POST", body: JSON.stringify({ ...region, version }) });
        closeModal();
        assetRevision++;
        imageHistory = null;
        if (mode === "assets") await loadAssets();
        else if (mode === "flow") renderFlowEditor();
        toast("裁剪已保存，原图已移入历史素材");
      });
    };
  }

  async function loadAssets() {
    try {
      const result = await api(`${taskPath()}/images`, { cache: "no-store" });
      assets = result.images || [];
      assetsError = "";
    } catch (error) {
      assets = null;
      assetsError = error.message;
    }
    if (mode === "assets" && assetView === "current") renderAssets();
  }

  function renameAssetModal(name, proposed = name) {
    if (dirtyModes.size) return toast("请先保存脚本或流程修改，再重命名素材", true);
    showModal(`
      <div class="modal-head">
        <div><h3>重命名素材</h3><p>${esc(name)}</p></div>
        <button class="modal-close" data-close-modal aria-label="关闭">×</button>
      </div>
      <form id="asset-rename-form">
        <div class="modal-body settings-body">
          <label class="field"><span>新文件名</span><input class="input" name="name" value="${esc(proposed)}" required></label>
          <p class="settings-hint">确认前可以查看脚本和流程中受影响的引用。</p>
        </div>
        <div class="modal-actions">
          <button class="secondary-button" type="button" data-close-modal>取消</button>
          <button class="primary-button" type="submit">查看引用</button>
        </div>
      </form>`);
    const form = dom.modal.querySelector("form");
    const input = form.elements.namedItem("name");
    input.focus();
    form.onsubmit = event => {
      event.preventDefault();
      const newName = input.value.trim();
      if (!newName) return toast("请输入文件名", true);
      if (newName === name) return closeModal();
      perform(async () => {
        const plan = await api(`${assetUrl(name)}/rename-preview`, { method: "POST", body: JSON.stringify({ name: newName }) });
        confirmAssetRename(name, plan);
      });
    };
  }

  function confirmAssetRename(name, plan) {
    const lines = plan.lines || [];
    const files = plan.flowFiles || [];
    showModal(`
      <div class="modal-head">
        <div><h3>确认素材重命名</h3><p>${esc(name)} → ${esc(plan.name)}</p></div>
        <button class="modal-close" data-close-modal aria-label="关闭">×</button>
      </div>
      <div class="modal-body rename-review">
        <p>${plan.scriptReferences ? `将同步更新 task.js 的 ${plan.scriptReferences} 处引用（${plan.scriptLines} 行）。`
          : "task.js 中没有匹配的文件名引用。"} </p>
        ${files.length ? `<p>同时更新流程引用：${esc(files.join("、"))}</p>` : ""}
        ${lines.length ? `<pre class="code-preview">${lines.map(line =>
          `${line.line}  - ${esc(line.before)}\n${line.line}  + ${esc(line.after)}`).join("\n\n")}</pre>` : ""}
        ${plan.scriptLines > lines.length ? `<p>仅展示前 ${lines.length} 行，保存时会同步更新全部匹配项。</p>` : ""}
      </div>
      <div class="modal-actions">
        <button class="secondary-button" data-rename-back>返回修改</button>
        <button class="primary-button" data-rename-confirm>确认重命名</button>
      </div>`, lines.length > 0);
    dom.modal.querySelector("[data-rename-back]").onclick = () => renameAssetModal(name, plan.name);
    dom.modal.querySelector("[data-rename-confirm]").onclick = () => perform(async () => {
      const result = await api(assetUrl(name), { method: "PUT", body: JSON.stringify({ name: plan.name }) });
      closeModal();
      const [data] = await Promise.all([api(taskPath()), loadAssets()]);
      current = data;
      flow = data.type === "flow" ? JSON.parse(data.source) : null;
      renderEditor();
      const synced = [
        result.scriptReferences ? `脚本 ${result.scriptReferences} 处引用` : "",
        result.flowFiles?.length ? "流程引用" : ""
      ].filter(Boolean);
      toast(`已重命名为 ${result.name}${synced.length ? `，已同步${synced.join("、")}` : ""}`);
    });
  }

  function deleteAsset(name) {
    if (!confirm(`删除素材「${name}」？使用该图片的脚本或流程将无法读取它。`)) return;
    perform(async () => {
      await api(assetUrl(name), { method: "DELETE" });
      await loadAssets();
      toast("素材已删除");
      await loadTasks();
    });
  }

  function createTaskModal() {
    showModal(`
      <div class="modal-head">
        <div><h3>新建任务</h3><p>创建后可立即在浏览器中编辑</p></div>
        <button class="modal-close" data-close-modal>×</button>
      </div>
      <div class="modal-body">
        <label class="field"><span>任务名称</span><input class="input" id="new-task-name" maxlength="50" placeholder="例如：每日签到"></label>
        <div class="field"><span>任务类型</span>
          <div class="choice-grid">
            <button class="choice active" data-new-type="script">JavaScript 脚本</button>
            <button class="choice" data-new-type="flow">可视化流程</button>
          </div>
        </div>
      </div>
      <div class="modal-actions">
        <button class="secondary-button" data-close-modal>取消</button>
        <button class="primary-button" id="confirm-create-task">创建</button>
      </div>`);
    let type = "script";
    dom.modal.querySelectorAll("[data-new-type]").forEach(button => {
      button.onclick = () => {
        type = button.dataset.newType;
        dom.modal.querySelectorAll("[data-new-type]").forEach(item => item.classList.toggle("active", item === button));
      };
    });
    dom.modal.querySelector("#confirm-create-task").onclick = async () => {
      const name = dom.modal.querySelector("#new-task-name").value.trim();
      if (!name) return toast("请输入任务名称", true);
      try {
        await api("/api/tasks", { method: "POST", body: JSON.stringify({ name, type }) });
        closeModal();
        await loadTasks();
        await openTask(name);
      } catch (error) {
        toast(error.message, true);
      }
    };
    setTimeout(() => dom.modal.querySelector("#new-task-name")?.focus(), 0);
  }

  function updateNodeProperty(key, value, rerender = true) {
    const found = findNode(selectedId);
    if (!found) return;
    const switchThreshold = key.match(/^switchThreshold:(\d+)Percent$/);
    if (switchThreshold) {
      const item = switchCaseAt(found.node, Number(switchThreshold[1]));
      if (!item) return;
      pushFlowUndoSnapshot();
      (item.props ||= {}).threshold = Math.max(0, Math.min(100, Number(value) || 0)) / 100;
      setDirty(true);
      if (rerender) renderFlowEditor();
      return;
    }
    const switchAsset = key.match(/^switchAsset:(\d+)$/);
    if (switchAsset) {
      const item = switchCaseAt(found.node, Number(switchAsset[1]));
      if (!item) return;
      pushFlowUndoSnapshot();
      (item.props ||= {}).asset = value;
      setDirty(true);
      if (rerender) renderFlowEditor();
      return;
    }
    const switchRegion = key.match(/^switchRegion:(\d+)$/);
    if (switchRegion) {
      const item = switchCaseAt(found.node, Number(switchRegion[1]));
      if (!item) return;
      pushFlowUndoSnapshot();
      (item.props ||= {}).region = value;
      setDirty(true);
      if (rerender) renderFlowEditor();
      return;
    }
    const multiThreshold = key.match(/^multiThreshold:(\d+)Percent$/);
    if (multiThreshold) {
      const index = Number(multiThreshold[1]);
      const images = Array.isArray(found.node.props?.images) ? found.node.props.images : [];
      if (!images[index]) return;
      pushFlowUndoSnapshot();
      images[index].threshold = Math.max(0, Math.min(100, Number(value) || 0)) / 100;
      setDirty(true);
      if (rerender) renderFlowEditor();
      return;
    }
    const multiAsset = key.match(/^multiAsset:(\d+)$/);
    if (multiAsset) {
      const index = Number(multiAsset[1]);
      const images = Array.isArray(found.node.props?.images) ? found.node.props.images : [];
      if (!images[index]) return;
      pushFlowUndoSnapshot();
      images[index].asset = value;
      setDirty(true);
      if (rerender) renderFlowEditor();
      return;
    }
    if (["thresholdPercent", "conditionThresholdPercent", "secondThresholdPercent"].includes(key)) {
      key = key.slice(0, -"Percent".length);
      value = Math.max(0, Math.min(100, Number(value) || 0)) / 100;
    }
    // 开关类属性由按钮的字符串取值传入，写入前转成布尔值
    if (["stable", "click", "toast"].includes(key)) value = value === true || value === "true";
    setNodeProperty(found.node, key, value);
    if (rerender) renderFlowEditor();
  }

  function setNodeProperty(node, key, value) {
    pushFlowUndoSnapshot();
    (node.props ||= {})[key] = value;
    // Older flows store parameters on the node; remove the old value so it can't override the edit.
    delete node[key];
    setDirty(true);
  }

  function chooseImage(nodeId, key) {
    pendingImageNode = { task: current, nodeId, key };
    dom.imageInput.value = "";
    dom.imageInput.click();
  }

  function assignNodeAsset(node, key, name) {
    const switchAsset = key.match(/^switchAsset:(\d+)$/);
    if (switchAsset) {
      const item = switchCaseAt(node, Number(switchAsset[1]));
      if (!item) return;
      pushFlowUndoSnapshot();
      (item.props ||= {}).asset = name;
      setDirty(true);
      renderFlowEditor();
      return;
    }
    const multiAsset = key.match(/^multiAsset:(\d+)$/);
    if (multiAsset) {
      const index = Number(multiAsset[1]);
      const images = Array.isArray(node.props?.images) ? node.props.images : [];
      if (!images[index]) return;
      pushFlowUndoSnapshot();
      images[index].asset = name;
      setDirty(true);
      renderFlowEditor();
      return;
    }
    setNodeProperty(node, key, name);
    renderFlowEditor();
  }

  function assetPickerSubtitle(key) {
    return key === "asset" ? "找图或等待步骤"
      : key.startsWith("multiAsset:") ? `多图匹配 · 图片 ${Number(key.split(":")[1]) + 1}`
      : key.startsWith("switchAsset:") ? `图片分支 · 命中图片 ${Number(key.split(":")[1]) + 1}`
      : key === "secondValue" ? "第二项图片条件" : "第一项图片条件";
  }

  function chooseTaskAsset(nodeId, key) {
    perform(async () => {
      await Promise.all([loadAssets(), loadTasks()]);
      const currentLabel = current.templateId ? "当前模板" : "当前任务";
      // 模板编辑时所有任务都可作为来源；普通任务编辑时排除自身。
      const otherTasks = tasks.filter(task => current.templateId || task.name !== current.name);
      const options = [
        `<option value="__current__">${currentLabel}「${esc(current.name)}」${assets ? `（${assets.length} 张）` : ""}</option>`,
        ...otherTasks.map(task =>
          `<option value="task:${esc(task.name)}">其他任务「${esc(task.name)}」（${Number(task.imageCount) || 0} 张）</option>`)
      ].join("");
      showModal(`
        <div class="modal-head">
          <div><h3>选择图片素材</h3><p>${assetPickerSubtitle(key)}</p></div>
          <button class="modal-close" data-close-modal aria-label="关闭">×</button>
        </div>
        <div class="modal-body asset-picker-body">
          <label class="field asset-source-field"><span>素材来源</span>
            <select class="input" id="asset-source-select">${options}</select>
          </label>
          <p class="settings-hint asset-source-hint" id="asset-source-hint" hidden>选用其他任务的图片会复制到${currentLabel}，不会修改原任务；同名图片会另存。</p>
          <div id="asset-picker-content"></div>
        </div>`, true);
      const select = dom.modal.querySelector("#asset-source-select");
      const hint = dom.modal.querySelector("#asset-source-hint");
      const content = dom.modal.querySelector("#asset-picker-content");
      let requestId = 0;

      function renderPickerGrid(list, sourceTask) {
        if (!list.length) {
          content.innerHTML = `<div class="assets-empty">${sourceTask ? "该任务还没有图片素材" : `${currentLabel}还没有图片素材`}</div>`;
          return;
        }
        content.innerHTML = `<div class="assets-grid">${list.map(asset => `
          <button class="asset-card asset-choice" data-pick-task-asset="${esc(asset.name)}" data-pick-task-source="${esc(sourceTask)}">
            <img src="${esc(sourceTask ? taskAssetPreviewUrl(sourceTask, asset) : assetPreviewUrl(asset.name, asset.version))}" alt="" loading="lazy">
            <strong>${esc(asset.name)}</strong>
          </button>`).join("")}</div>`;
      }

      async function renderAssetSource() {
        const source = select.value;
        const sourceTask = source.startsWith("task:") ? source.slice("task:".length) : "";
        hint.hidden = !sourceTask;
        const id = ++requestId;
        if (!sourceTask) {
          if (assetsError) {
            content.innerHTML = `<div class="assets-empty"><p>${esc(assetsError)}</p></div>`;
          } else {
            renderPickerGrid(assets || [], "");
          }
          return;
        }
        content.innerHTML = '<div class="assets-empty" role="status">正在加载素材…</div>';
        try {
          const result = await api(`/api/tasks/${encodeURIComponent(sourceTask)}/images`, { cache: "no-store" });
          if (id !== requestId || select.value !== source) return;
          renderPickerGrid(result.images || [], sourceTask);
        } catch (error) {
          if (id !== requestId || select.value !== source) return;
          content.innerHTML = `<div class="assets-empty"><p>${esc(error.message)}</p></div>`;
        }
      }

      select.onchange = () => { renderAssetSource(); };
      content.onclick = event => {
        const button = event.target.closest("[data-pick-task-asset]");
        if (!button) return;
        const assetName = button.dataset.pickTaskAsset;
        const sourceTask = button.dataset.pickTaskSource;
        if (!sourceTask) {
          const found = findNode(nodeId);
          if (!found) return;
          assignNodeAsset(found.node, key, assetName);
          closeModal();
          return;
        }
        perform(async () => {
          const result = await api(`${taskPath()}/images/copy`, {
            method: "POST",
            body: JSON.stringify({ sourceTask, name: assetName })
          });
          assets = null;
          await loadAssets();
          const found = findNode(nodeId);
          if (!found) return;
          assignNodeAsset(found.node, key, result.name);
          closeModal();
          const message = result.reused
            ? `${currentLabel}已有相同素材，已选用 ${result.name}`
            : result.name === assetName
              ? `已从「${sourceTask}」复制素材 ${result.name}`
              : `已从「${sourceTask}」复制并另存为 ${result.name}`;
          toast(message);
          await loadTasks();
        });
      };
      renderAssetSource();
    });
  }

  async function uploadAsset(file) {
    if (file.size > 15 * 1024 * 1024) throw new Error(`${file.name} 超过 15 MB`);
    const data = await fileToBase64(file);
    return api(`${taskPath()}/images`, {
      method: "POST",
      body: JSON.stringify({ name: file.name, data })
    });
  }

  dom.imageInput.addEventListener("change", () => {
    const file = dom.imageInput.files?.[0];
    const picker = pendingImageNode;
    pendingImageNode = null;
    const found = picker?.task === current && mode === "flow" ? findNode(picker.nodeId) : null;
    if (!file || !found) return;
    perform(async () => {
      const result = await uploadAsset(file);
      assets = null;
      assignNodeAsset(found.node, picker.key, result.name);
      toast(`已导入 ${result.name}`);
      await loadTasks();
    });
  });

  dom.assetInput.addEventListener("change", () => {
    const files = Array.from(dom.assetInput.files);
    if (!files.length || mode !== "assets" || !current) return;
    perform(async () => {
      let uploaded = 0;
      const failures = [];
      for (const file of files) {
        try {
          await uploadAsset(file);
          uploaded++;
        } catch (error) {
          failures.push(error.message);
        }
      }
      await loadAssets();
      if (uploaded) await loadTasks();
      toast(failures.length ? `已上传 ${uploaded} 张，${failures.length} 张失败：${failures[0]}` : `已上传 ${uploaded} 张图片`, Boolean(failures.length));
    });
  });

  function fileToBase64(file) {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(String(reader.result).split(",")[1] || "");
      reader.onerror = () => reject(new Error("读取图片失败"));
      reader.readAsDataURL(file);
    });
  }

  document.addEventListener("click", event => {
    // 拖动刚结束时忽略随后的 click，避免误触任务或按钮。
    if (suppressNextClick) {
      suppressNextClick = false;
      event.preventDefault();
      return;
    }
    const pageLink = event.target.closest("[data-page]");
    if (pageLink) {
      event.preventDefault();
      if (!busy && !drag) {
        if (pageLink.dataset.page !== "templates" && current?.templateId) {
          if (!confirmDiscard()) return;
          restoreTaskEditor();
        }
        location.hash = pageLink.dataset.page;
      }
      return;
    }
    if (busy) return;
    const target = event.target;
    if (target.closest("[data-open-templates]")) return dom.templateRail.classList.toggle("open");
    const managedTemplate = target.closest("[data-manage-template]");
    if (managedTemplate) {
      if (current?.templateId === managedTemplate.dataset.manageTemplate) return dom.templateRail.classList.remove("open");
      if (current?.templateId && !confirmDiscard()) return;
      return perform(() => activateTemplateEditor(managedTemplate.dataset.manageTemplate));
    }
    const libraryTab = target.closest("[data-library-view]");
    if (libraryTab) {
      libraryView = libraryTab.dataset.libraryView;
      if (libraryView === "templates") return perform(async () => {
        try { await loadTemplates(); } finally { refreshLibraryView(); }
      });
      if (libraryView === "snippets") return perform(async () => {
        try { await loadSnippets(); } finally { refreshLibraryView(); }
      });
      return refreshLibraryView();
    }
    if (target.closest("[data-refresh-templates]")) return perform(async () => {
      try { await loadTemplates(); } finally { refreshLibraryView(); }
    });
    if (target.closest("[data-refresh-snippets]")) return perform(async () => {
      try { await loadSnippets(); } finally { refreshLibraryView(); }
    });
    const deleteSnippet = target.closest("[data-delete-snippet]");
    if (deleteSnippet) {
      const entry = snippets.find(item => item.id === deleteSnippet.dataset.deleteSnippet);
      if (!entry) return;
      if (!confirm(`删除代码片段「${entry.name}」？已插入流程中的步骤会保留。`)) return;
      return perform(async () => {
        await api(`/api/flow-snippets/${encodeURIComponent(entry.id)}`, {
          method: "DELETE", headers: { "If-Match": String(entry.revision) }
        });
        await loadSnippets();
        refreshLibraryView();
        toast("代码片段已删除");
      });
    }
    if (target.closest("#exit-template")) {
      if (confirmDiscard()) restoreTaskEditor();
      return;
    }
    if (target.closest("[data-new-template]")) {
      return templateModal();
    }
    if (target.closest("[data-save-selection-template]")) {
      const found = findNode(selectedId);
      if (found) templateModal(null, [found.node]);
      return;
    }
    const editTemplate = target.closest("[data-edit-template]");
    if (editTemplate) {
      if (current?.templateId && !confirmDiscard()) return;
      return perform(() => activateTemplateEditor(editTemplate.dataset.editTemplate));
    }
    const templateSettings = target.closest("[data-template-settings]");
    if (templateSettings) {
      const entry = templates.find(item => item.id === templateSettings.dataset.templateSettings);
      if (entry) templateModal(current?.templateId === entry.id ? { ...entry, revision: current.revision } : entry);
      return;
    }
    const groupButton = target.closest("[data-group-id]");
    if (groupButton) {
      if (drag) return;
      activeGroupId = groupButton.dataset.groupId;
      renderGroupsPage();
      return;
    }
    const addToGroup = target.closest("[data-add-group-task]");
    if (addToGroup) return addGroupTask(activeGroupId, addToGroup.dataset.addGroupTask);
    const removeFromGroup = target.closest("[data-remove-group-task]");
    if (removeFromGroup) return removeGroupTask(removeFromGroup.dataset.removeGroupTask);
    const taskButton = target.closest("[data-task]");
    if (taskButton) return openTask(taskButton.dataset.task);

    const modeTab = target.closest(".tab[data-mode]");
    if (modeTab && current) {
      const requested = modeTab.dataset.mode;
      if (requested === "flow" && current.type !== "flow") return;
      mode = requested;
      selectedId = null;
      renderEditor();
      if (mode === "assets") perform(refreshAssetView);
      return;
    }
    const modeJump = target.closest("[data-mode-jump]");
    if (modeJump) {
      mode = modeJump.dataset.modeJump;
      renderEditor();
      return;
    }

    if (target.closest("#create-task") || target.closest("#empty-create")) return createTaskModal();
    if (target.closest("#export-all-tasks")) return exportAllTasks();
    if (target.closest("#create-group,[data-create-group]")) return groupModal();
    if (target.closest("#edit-group,[data-manage-group]")) return groupModal(groups.find(group => group.id === activeGroupId));
    if (target.closest("#refresh-groups")) return perform(loadTasks);
    if (target.closest("#open-tasks") || target.closest("#empty-tasks")) {
      (current?.templateId ? dom.templateRail : dom.taskRail).classList.toggle("open");
      return;
    }
    if (target.closest("#save-task")) return saveCurrent();
    if (target.closest("#publish-task") && current && !current.templateId) {
      // 公开内容取自手机中已保存的任务，避免把编辑器未保存的内容误认作发布版本。
      return openMarketPublisher();
    }
    if (target.closest("#task-settings")) return current.templateId
      ? templateModal({ id: current.templateId, name: current.name, description: current.description, revision: current.revision })
      : taskSettingsModal();
    const assetTab = target.closest("[data-asset-view]");
    if (assetTab) {
      assetView = assetTab.dataset.assetView;
      renderAssets();
      return perform(refreshAssetView);
    }
    if (target.closest("[data-upload-assets]")) {
      dom.assetInput.value = "";
      return dom.assetInput.click();
    }
    if (target.closest("[data-reload-assets]")) return perform(refreshAssetView);
    const crop = target.closest("[data-crop-asset]");
    if (crop) return openCrop(crop.dataset.cropAsset);
    const restore = target.closest("[data-restore-asset]");
    if (restore) return restoreAsset(restore.dataset.restoreAsset);
    const historyPreview = target.closest("[data-preview-history]");
    if (historyPreview) {
      const entry = imageHistory?.find(item => item.id === historyPreview.dataset.previewHistory);
      if (entry) previewAsset(entry.name, entry.id);
      return;
    }
    const rename = target.closest("[data-rename-asset]");
    if (rename) return renameAssetModal(rename.dataset.renameAsset);
    const remove = target.closest("[data-delete-asset]");
    if (remove) return deleteAsset(remove.dataset.deleteAsset);
    if (target.closest("#preview-code")) return showCodePreview();
    const previewButton = target.closest("[data-preview-asset]");
    if (previewButton) return previewAsset(previewButton.dataset.previewAsset);
    if (target.closest("[data-close-modal]")) return closeModal();
    if (target === dom.modal) return closeModal();

    const categoryButton = target.closest("[data-category]");
    if (categoryButton) {
      category = categoryButton.dataset.category;
      if (!dom.modal.hidden && dom.modal.querySelector(".library-modal-grid")) {
        openLibrary(insertTarget);
      } else {
        renderFlowEditor();
      }
      return;
    }
    const canvasButton = target.closest("[data-canvas-action]");
    if (canvasButton) return canvasAction(canvasButton.closest(".flow-canvas"), canvasButton.dataset.canvasAction);
    if (target.closest("[data-open-library]")) return openLibrary(insertTarget);
    if (target.matches(".flow-canvas:not(.group-canvas)") && selectedId) {
      selectedId = null;
      renderFlowEditor();
      return;
    }

    const drop = target.closest("[data-drop]");
    if (drop) {
      insertTarget = {
        parentId: drop.dataset.parent || null,
        slot: drop.dataset.slot,
        index: Number(drop.dataset.index)
      };
      return openLibrary(insertTarget);
    }
    const inlineAdd = target.closest("[data-inline-add]");
    if (inlineAdd) {
      const list = listAt(inlineAdd.dataset.parent, inlineAdd.dataset.slot);
      return openLibrary({
        parentId: inlineAdd.dataset.parent,
        slot: inlineAdd.dataset.slot,
        index: list?.length || 0
      });
    }

    const selectButton = target.closest("[data-select]");
    if (selectButton) {
      selectedId = selectButton.dataset.select;
      renderFlowEditor();
      return;
    }
    const foldButton = target.closest("[data-fold]");
    if (foldButton) {
      const id = foldButton.dataset.fold;
      expanded.has(id) ? expanded.delete(id) : expanded.add(id);
      renderFlowEditor();
      return;
    }
    const choice = target.closest("[data-choice-key]");
    if (choice) return updateNodeProperty(choice.dataset.choiceKey, choice.dataset.choiceValue);
    const convertButton = target.closest("[data-convert-type]");
    if (convertButton) return convertImageNode(selectedId, convertButton.dataset.convertType);
    const selectAsset = target.closest("[data-select-asset]");
    if (selectAsset) return chooseTaskAsset(selectedId, selectAsset.dataset.selectAsset);
    const uploadImage = target.closest("[data-pick-image]");
    if (uploadImage) return chooseImage(selectedId, uploadImage.dataset.pickImage);
    const removeImage = target.closest("[data-remove-image]");
    if (removeImage) return updateNodeProperty(removeImage.dataset.removeImage, "");
    const addMatchImage = target.closest("[data-add-match-image]");
    if (addMatchImage) {
      const found = findNode(selectedId);
      if (!found) return;
      if (!Array.isArray(found.node.props.images)) found.node.props.images = [];
      pushFlowUndoSnapshot();
      found.node.props.images.push({ asset: "", threshold: 0.9 });
      setDirty(true);
      renderFlowEditor();
      return;
    }
    const removeMatchImage = target.closest("[data-remove-match-image]");
    if (removeMatchImage) {
      const found = findNode(selectedId);
      const images = found?.node.props?.images;
      if (!Array.isArray(images) || images.length <= 1) return;
      pushFlowUndoSnapshot();
      images.splice(Number(removeMatchImage.dataset.removeMatchImage), 1);
      setDirty(true);
      renderFlowEditor();
      return;
    }
    const addSwitchCase = target.closest("[data-add-switch-case]");
    if (addSwitchCase) {
      const found = findNode(selectedId);
      if (!found) return;
      const item = newSwitchCase();
      pushFlowUndoSnapshot();
      if (!Array.isArray(found.node.children)) found.node.children = [];
      found.node.children.push(item);
      expanded.add(found.node.id);
      setDirty(true);
      renderFlowEditor();
      return;
    }
    const removeSwitchCase = target.closest("[data-remove-switch-case]");
    if (removeSwitchCase) {
      const found = findNode(selectedId);
      const cases = switchCases(found?.node);
      if (!found || cases.length <= 1 || !Array.isArray(found.node.children)) return;
      const victim = cases[Number(removeSwitchCase.dataset.removeSwitchCase)];
      if (!victim) return;
      pushFlowUndoSnapshot();
      found.node.children = found.node.children.filter(child => child !== victim);
      setDirty(true);
      renderFlowEditor();
      return;
    }
    const toggleSwitchClick = target.closest("[data-toggle-switch-click]");
    if (toggleSwitchClick) {
      const item = switchCaseAt(findNode(selectedId)?.node, Number(toggleSwitchClick.dataset.toggleSwitchClick));
      if (!item) return;
      pushFlowUndoSnapshot();
      (item.props ||= {}).click = !item.props.click;
      setDirty(true);
      renderFlowEditor();
      return;
    }
    if (target.closest("[data-batch-enable]")) return batchEnableModal();
    if (target.closest("[data-duplicate]")) return duplicateNode(selectedId);
    if (target.closest("[data-delete]")) return deleteSelectedNode();
    const moveButton = target.closest("[data-move]");
    if (moveButton) {
      const found = findNode(selectedId);
      if (!found) return;
      const direction = Number(moveButton.dataset.move);
      const destination = found.index + direction;
      if (destination < 0 || destination >= found.list.length) return;
      pushFlowUndoSnapshot();
      const [node] = found.list.splice(found.index, 1);
      found.list.splice(destination, 0, node);
      setDirty(true);
      renderFlowEditor();
    }
  });

  document.addEventListener("input", event => {
    if (event.target === dom.search) renderTaskList();
    if (event.target === dom.groupSearch) renderGroupsPage();
    if (event.target === dom.templateSearch) renderTemplateList();
    if (event.target.id === "group-task-search") {
      groupTaskQuery = event.target.value;
      renderGroupTaskSources();
    }
  });

  document.addEventListener("change", event => {
    const found = findNode(selectedId);
    if (!found) return;
    if (event.target.matches("[data-title]")) {
      pushFlowUndoSnapshot();
      found.node.title = event.target.value.trim() || found.node.type;
      setDirty(true);
      renderFlowEditor();
    } else if (event.target.matches("[data-enabled]")) {
      pushFlowUndoSnapshot();
      found.node.enabled = event.target.checked;
      setDirty(true);
      renderFlowEditor();
    } else if (event.target.matches("[data-prop]")) {
      const key = event.target.dataset.prop;
      const value = event.target.dataset.number ? Number(event.target.value) : event.target.value;
      updateNodeProperty(key, value);
    } else if (event.target.matches("[data-gesture-points]")) {
      // 轨迹点以分号或换行分隔，每项为 x,y；解析失败时保留原值并提示。
      const points = event.target.value.split(/[;\n]+/).map(part => part.trim()).filter(Boolean).map(part => {
        const values = part.split(/[,\s]+/).filter(Boolean).map(Number);
        return values.length >= 2 && values.slice(0, 2).every(value => Number.isFinite(value) && value >= 0)
          ? [Math.round(values[0]), Math.round(values[1])]
          : null;
      });
      if (points.length < 2 || points.some(point => !point)) {
        toast("轨迹手势至少需要 2 个有效的 x,y 坐标点", true);
        renderFlowEditor();
        return;
      }
      pushFlowUndoSnapshot();
      (found.node.props ||= {}).points = points;
      setDirty(true);
      renderFlowEditor();
    }
  });

  /** 卡片拖动入口：鼠标立即生效；触屏长按 400ms 后生效，避免和页面滚动冲突。 */
  function beginCardDrag(event, draft, card) {
    draft.pointerId = event.pointerId;
    draft.startX = event.clientX;
    draft.startY = event.clientY;
    draft.active = false;
    draft.target = null;
    draft.card = card;
    draft.armed = event.pointerType === "mouse";
    drag = draft;
    if (draft.armed) {
      // 不阻止默认事件，短按仍按普通点击处理；拖动阈值与 click 屏蔽负责区分。
      card.setPointerCapture?.(event.pointerId);
      return;
    }
    draft.pressTimer = setTimeout(() => {
      if (drag !== draft) return;
      draft.armed = true;
      card.setPointerCapture?.(event.pointerId);
      navigator.vibrate?.(12);
    }, 400);
  }

  document.addEventListener("pointerdown", event => {
    if (busy || drag || !event.isPrimary || event.button !== 0) return;
    // 任务列表：整行都可以拖动；搜索过滤时不挂 data-task-row，避免只保存部分顺序。
    const orderRow = event.target.closest("[data-task-row]");
    if (orderRow && dom.taskList.contains(orderRow)) {
      beginCardDrag(event, { kind: "task-order", name: orderRow.dataset.taskRow }, orderRow);
      return;
    }
    const snippetCard = event.target.closest("[data-snippet-card]");
    if (snippetCard) {
      if (event.target.closest("[data-delete-snippet]")) return;
      const handle = event.target.closest("[data-snippet-drag]");
      if (!handle && event.pointerType !== "mouse") return;
      const entry = snippets.find(item => item.id === snippetCard.dataset.snippetCard);
      if (!entry?.nodeCount) return;
      drag = { kind: "snippet", id: entry.id, label: entry.name, pointerId: event.pointerId,
        startX: event.clientX, startY: event.clientY, active: false, target: null,
        fromModal: Boolean(snippetCard.closest(".library-modal-grid")) };
      (handle || snippetCard).setPointerCapture?.(event.pointerId);
      if (handle) event.preventDefault();
      return;
    }
    const templateCard = event.target.closest("[data-template-card]");
    if (templateCard) {
      if (event.target.closest("[data-edit-template],[data-template-settings]")) return;
      const handle = event.target.closest("[data-template-drag]");
      if (!handle && event.pointerType !== "mouse") return;
      const entry = templates.find(item => item.id === templateCard.dataset.templateCard);
      if (!entry?.nodeCount) return;
      drag = { kind: "template", id: entry.id, label: entry.name, pointerId: event.pointerId,
        startX: event.clientX, startY: event.clientY, active: false, target: null,
        fromModal: Boolean(templateCard.closest(".library-modal-grid")) };
      (handle || templateCard).setPointerCapture?.(event.pointerId);
      if (handle) event.preventDefault();
      return;
    }
    // 分组成员与任务库：按住卡片任意位置即可拖动，触屏需长按；按钮保留原点击行为。
    const sourceCard = event.target.closest("[data-group-task-source]");
    if (sourceCard && !event.target.closest("button")) {
      beginCardDrag(event, { kind: "group-task", name: sourceCard.dataset.groupTaskSource }, sourceCard);
      return;
    }
    const taskCard = event.target.closest("[data-task-entry]");
    if (taskCard && !event.target.closest("button")) {
      beginCardDrag(event, { kind: "task", groupId: activeGroupId, name: taskCard.dataset.taskEntry }, taskCard);
      return;
    }
    const handle = event.target.closest("[data-drag]");
    if (handle) {
      event.preventDefault();
      const found = findNode(handle.dataset.drag);
      if (!found) return;
      drag = {
        kind: "node",
        id: handle.dataset.drag,
        label: nodeTitle(found.node),
        pointerId: event.pointerId,
        startX: event.clientX,
        startY: event.clientY,
        target: null,
        active: false
      };
      handle.setPointerCapture?.(event.pointerId);
      return;
    }

    const libraryCard = event.target.closest("[data-add-def]");
    if (!libraryCard) return;
    const libraryHandle = event.target.closest("[data-library-drag]");
    if (!libraryHandle && event.pointerType !== "mouse") return;
    drag = {
      kind: "library",
      defIndex: Number(libraryCard.dataset.addDef),
      pointerId: event.pointerId,
      startX: event.clientX,
      startY: event.clientY,
      target: null,
      active: false,
      fromModal: Boolean(libraryCard.closest(".library-modal-grid"))
    };
    (libraryHandle || libraryCard).setPointerCapture?.(event.pointerId);
    if (libraryHandle) {
      event.preventDefault();
    }
  });

  document.addEventListener("pointermove", event => {
    if (drag?.pointerId !== event.pointerId) return;
    if (drag.armed === false) {
      // 触屏尚未长按成功：手指移动视为滚动，取消本次待拖动。
      if (Math.hypot(event.clientX - drag.startX, event.clientY - drag.startY) > 8) {
        clearTimeout(drag.pressTimer);
        drag = null;
      }
      return;
    }
    if (!drag.active) {
      if (Math.hypot(event.clientX - drag.startX, event.clientY - drag.startY) < 6) return;
      drag.active = true;
      if (drag.fromModal) {
        document.documentElement.setPointerCapture(event.pointerId);
        dom.modal.hidden = true;
      }
      const label = ["node", "template", "snippet"].includes(drag.kind) ? drag.label
        : ["task", "group-task", "task-order"].includes(drag.kind) ? drag.name
        : catalogFlat[drag.defIndex]?.[1] || "添加模块";
      createDragGhost(label, event);
      document.body.classList.add("dragging-module");
    }
    event.preventDefault();
    drag.ghost.style.left = `${event.clientX + 12}px`;
    drag.ghost.style.top = `${event.clientY - 34}px`;
    drag.point = { x: event.clientX, y: event.clientY };
    if (drag.kind === "task-order") {
      moveTaskOrderRow(event.clientY);
      if (!drag.panFrame) drag.panFrame = requestAnimationFrame(scrollWhileTaskOrdering);
      return;
    }
    if (["task", "group-task"].includes(drag.kind)) {
      updateTaskDrop(event.clientX, event.clientY);
      if (!drag.panFrame) drag.panFrame = requestAnimationFrame(scrollWhileTaskDragging);
      return;
    }
    updateModuleDrop(event.clientX, event.clientY);
    if (!drag.panFrame) drag.panFrame = requestAnimationFrame(panWhileDragging);
  });

  function updateTaskDrop(x, y) {
    clearGroupDropHighlights();
    drag.target = null;
    const hit = document.elementFromPoint(x, y);
    const groupCard = hit?.closest("[data-group-id]");
    if (groupCard && dom.groupList.contains(groupCard)) {
      groupCard.classList.add("group-drop-target");
      drag.target = { groupId: groupCard.dataset.groupId, name: null, after: true };
      return;
    }
    const canvas = dom.groupMembers?.closest(".group-canvas");
    if (!canvas?.contains(hit) || hit.closest("[data-canvas-controls]")) return;
    const row = hit?.closest("[data-task-entry]");
    if (!row) {
      canvas.classList.add("drop-target");
      const group = groups.find(item => item.id === activeGroupId);
      drag.target = { groupId: activeGroupId, name: group?.taskNames.at(-1) || null, after: true };
      return;
    }
    if (drag.kind === "task" && row.dataset.taskEntry === drag.name) return;
    const bounds = row.getBoundingClientRect();
    const after = y >= (bounds.top + bounds.bottom) / 2;
    row.classList.add(after ? "drop-after" : "drop-before");
    drag.target = { groupId: activeGroupId, name: row.dataset.taskEntry, after };
  }

  /** 拖动任务列表行：按指针位置在 DOM 中插入，松手后再一次性保存。 */
  function moveTaskOrderRow(y) {
    const row = [...dom.taskList.querySelectorAll("[data-task-row]")]
      .find(item => item.dataset.taskRow === drag?.name);
    if (!row) return;
    row.classList.add("task-row-dragging");
    const others = [...dom.taskList.querySelectorAll("[data-task-row]")].filter(item => item !== row);
    const hit = others.find(item => {
      const bounds = item.getBoundingClientRect();
      return y >= bounds.top && y <= bounds.bottom;
    });
    if (hit) {
      const bounds = hit.getBoundingClientRect();
      dom.taskList.insertBefore(row, y >= (bounds.top + bounds.bottom) / 2 ? hit.nextSibling : hit);
      return;
    }
    const bounds = dom.taskList.getBoundingClientRect();
    if (y < bounds.top) dom.taskList.insertBefore(row, dom.taskList.firstElementChild);
    else if (y > bounds.bottom) dom.taskList.appendChild(row);
  }

  function scrollWhileTaskOrdering() {
    if (!drag || drag.kind !== "task-order") return;
    drag.panFrame = null;
    const { y } = drag.point;
    const bounds = dom.taskList.getBoundingClientRect();
    if (y < bounds.top || y > bounds.bottom) return;
    const edge = Math.min(48, bounds.height / 4);
    const delta = y < bounds.top + edge ? -10 : y > bounds.bottom - edge ? 10 : 0;
    if (!delta) return;
    dom.taskList.scrollTop += delta;
    moveTaskOrderRow(y);
    drag.panFrame = requestAnimationFrame(scrollWhileTaskOrdering);
  }

  function scrollWhileTaskDragging() {
    if (!drag || !["task", "group-task"].includes(drag.kind)) return;
    drag.panFrame = null;
    const { x, y } = drag.point;
    const canvas = dom.groupMembers?.closest(".group-canvas");
    if (canvas) {
      const bounds = canvas.getBoundingClientRect();
      if (x >= bounds.left && x <= bounds.right && y >= bounds.top && y <= bounds.bottom) {
        const edge = Math.min(48, bounds.width / 4, bounds.height / 4);
        const speed = (start, end) => edge <= 0 ? 0 : Math.max(0, 1 - end / edge) * 10 - Math.max(0, 1 - start / edge) * 10;
        const dx = speed(x - bounds.left, bounds.right - x);
        const dy = speed(y - bounds.top, bounds.bottom - y);
        if (dx || dy) {
          moveCanvas(canvas, -dx, -dy);
          updateTaskDrop(x, y);
          drag.panFrame = requestAnimationFrame(scrollWhileTaskDragging);
        }
        return;
      }
    }
    const container = [dom.groupList, dom.groupSources].find(element => {
      if (!element) return false;
      const bounds = element.getBoundingClientRect();
      return x >= bounds.left && x <= bounds.right && y >= bounds.top && y <= bounds.bottom;
    });
    if (!container) return;
    const bounds = container.getBoundingClientRect();
    const edgeX = Math.min(40, bounds.width / 3);
    const edgeY = Math.min(40, bounds.height / 3);
    const speed = (start, end, edge) => edge <= 0 ? 0 : Math.max(0, 1 - end / edge) * 10 - Math.max(0, 1 - start / edge) * 10;
    const dx = container.scrollWidth > container.clientWidth ? speed(x - bounds.left, bounds.right - x, edgeX) : 0;
    const dy = container.scrollHeight > container.clientHeight ? speed(y - bounds.top, bounds.bottom - y, edgeY) : 0;
    if (!dx && !dy) return;
    container.scrollLeft += dx;
    container.scrollTop += dy;
    updateTaskDrop(x, y);
    drag.panFrame = requestAnimationFrame(scrollWhileTaskDragging);
  }

  document.addEventListener("keydown", event => {
    const orderRow = event.target.closest("[data-task-row]");
    if (orderRow && !busy && !drag && ["ArrowUp", "ArrowDown"].includes(event.key)) {
      event.preventDefault();
      const names = tasks.map(task => task.name);
      const from = names.indexOf(orderRow.dataset.taskRow);
      const to = from + (event.key === "ArrowDown" ? 1 : -1);
      if (from < 0 || to < 0 || to >= names.length) return;
      names.splice(to, 0, names.splice(from, 1)[0]);
      saveTaskOrder(names, orderRow.dataset.taskRow);
      return;
    }
    const handle = event.target.closest("[data-task-entry]");
    if (!handle || busy || drag || !["ArrowUp", "ArrowDown"].includes(event.key)) return;
    event.preventDefault();
    const group = groups.find(item => item.id === activeGroupId);
    if (!group) return;
    const index = group.taskNames.indexOf(handle.dataset.taskEntry);
    const targetName = group.taskNames[index + (event.key === "ArrowDown" ? 1 : -1)];
    if (targetName) moveGroupTask(group.id, handle.dataset.taskDrag, targetName, event.key === "ArrowDown");
  });

  function updateModuleDrop(x, y) {
    clearDropHighlights();
    const pointTarget = document.elementFromPoint(x, y);
    const hit = pointTarget?.closest("[data-drop],[data-inline-add]");
    if (hit) {
      const parentId = hit.dataset.parent || null;
      const slot = hit.dataset.slot;
      drag.target = {
        parentId,
        slot,
        index: hit.hasAttribute("data-inline-add") ? listAt(parentId, slot)?.length || 0 : Number(hit.dataset.index)
      };
      hit.classList.add("drag-over");
      return;
    }

    drag.target = null;
    if (!["library", "template", "snippet"].includes(drag.kind) || !pointTarget) return;
    const flowList = pointTarget.closest("[data-flow-list]");
    const container = pointTarget.closest(
      '.flow-node[data-type="sequence"], .flow-node[data-type="repeat"], .flow-node[data-type="condition"]'
    );
    if (container && (!flowList || !container.contains(flowList))) {
      const parentId = container.dataset.node;
      const slot = container.dataset.type === "condition" ? "then" : "children";
      drag.target = {
        parentId,
        slot,
        index: listAt(parentId, slot)?.length || 0
      };
      container.classList.add("drag-over");
    } else if (flowList) {
      drag.target = {
        parentId: flowList.dataset.parent || null,
        slot: flowList.dataset.slot,
        index: Number(flowList.dataset.length)
      };
      flowList.classList.add("drag-over");
    }
  }

  function panWhileDragging() {
    if (!drag) return;
    drag.panFrame = null;
    const canvas = dom.content.querySelector(".flow-canvas");
    if (!canvas || !drag.point) return;
    const { x, y } = drag.point;
    const bounds = canvas.getBoundingClientRect();
    if (x < bounds.left || x > bounds.right || y < bounds.top || y > bounds.bottom) return;
    const edge = Math.min(48, bounds.width / 4, bounds.height / 4);
    if (edge <= 0) return;
    const speed = (fromStart, fromEnd) => Math.max(0, 1 - fromStart / edge) * 13 - Math.max(0, 1 - fromEnd / edge) * 13;
    const dx = speed(x - bounds.left, bounds.right - x);
    const dy = speed(y - bounds.top, bounds.bottom - y);
    if (!dx && !dy) return;
    moveCanvas(canvas, dx, dy);
    updateModuleDrop(x, y);
    drag.panFrame = requestAnimationFrame(panWhileDragging);
  }

  document.addEventListener("pointerup", event => {
    if (drag?.pointerId !== event.pointerId) return;
    const state = drag;
    drag = null;
    clearTimeout(state.pressTimer);
    if (state.panFrame) cancelAnimationFrame(state.panFrame);
    state.ghost?.remove();
    document.body.classList.remove("dragging-module");
    clearDropHighlights();
    if (!state.active) return;
    // 拖动结束后浏览器仍会派发 click，屏蔽这次点击避免误开任务。
    suppressNextClick = true;
    setTimeout(() => { suppressNextClick = false; }, 400);
    if (state.kind === "task-order") {
      const names = [...dom.taskList.querySelectorAll("[data-task-row]")].map(row => row.dataset.taskRow);
      const before = tasks.map(task => task.name);
      if (names.length === before.length && names.some((name, index) => name !== before[index])) {
        saveTaskOrder(names, state.name);
      } else {
        renderTaskList();
      }
      return;
    }
    if (["task", "group-task"].includes(state.kind)) {
      if (state.target) {
        const target = state.target;
        if (state.kind === "task" && state.groupId === target.groupId) {
          if (target.name) moveGroupTask(state.groupId, state.name, target.name, target.after);
        } else addGroupTask(target.groupId, state.name, target.name, target.after);
      }
      return;
    }
    if (!state.target && ["library", "template", "snippet"].includes(state.kind)) {
      const dropPoint = document.elementFromPoint(event.clientX, event.clientY);
      if (dropPoint?.closest(".flow-canvas") && !dropPoint.closest("[data-canvas-controls]")) {
        state.target = {
          parentId: null,
          slot: "children",
          index: flow?.nodes?.length || 0
        };
      }
    }
    if (state.fromModal) dom.modal.hidden = false;
    if (!state.target) return;
    if (state.kind === "node") {
      if (moveNode(state.id, state.target)) renderFlowEditor();
    } else if (state.kind === "template") {
      insertTemplate(state.id, state.target);
    } else if (state.kind === "snippet") {
      insertSnippet(state.id, state.target);
    } else {
      addModule(state.defIndex, state.target);
    }
  });

  document.addEventListener("pointercancel", event => {
    if (drag?.pointerId !== event.pointerId) return;
    clearTimeout(drag.pressTimer);
    if (drag.panFrame) cancelAnimationFrame(drag.panFrame);
    drag.ghost?.remove();
    if (drag.fromModal) dom.modal.hidden = false;
    const reorderCancelled = drag.kind === "task-order";
    drag = null;
    document.body.classList.remove("dragging-module");
    clearDropHighlights();
    if (reorderCancelled) renderTaskList();
  });

  // 长按拖动的触屏场景下阻止页面跟随滚动，松手后恢复。
  document.addEventListener("touchmove", event => {
    if (drag?.armed) event.preventDefault();
  }, { passive: false });

  // 触屏长按开始拖动后屏蔽系统上下文菜单。
  document.addEventListener("contextmenu", event => {
    if (drag?.armed) event.preventDefault();
  });

  function clearGroupDropHighlights() {
    dom.groupMembers?.querySelectorAll(".drop-before,.drop-after").forEach(row => row.classList.remove("drop-before", "drop-after"));
    dom.groupMembers?.classList.remove("drop-target");
    dom.groupDetail.querySelector(".group-canvas")?.classList.remove("drop-target");
    dom.groupList.querySelectorAll(".group-drop-target").forEach(row => row.classList.remove("group-drop-target"));
  }

  function clearDropHighlights() {
    clearGroupDropHighlights();
    document.querySelectorAll(".drop-zone.drag-over, .inline-add.drag-over, .empty-flow.drag-over, .flow-node.drag-over, .flow-list.drag-over")
      .forEach(element => element.classList.remove("drag-over"));
  }

  function createDragGhost(label, event) {
    const ghost = document.createElement("div");
    ghost.className = "drag-ghost";
    ghost.textContent = label;
    ghost.style.left = `${event.clientX + 12}px`;
    ghost.style.top = `${event.clientY - 34}px`;
    document.body.appendChild(ghost);
    drag.ghost = ghost;
  }

  window.addEventListener("beforeunload", event => {
    if (!dirtyModes.size && !templateReturnState?.dirtyModes.length) return;
    event.preventDefault();
    event.returnValue = "";
  });

  const marketHistory = window.createMarketHistory({
    root: dom.marketHistoryPage, api, esc,
    onLogin: () => openMarketPublisher(() => {
      closeModal();
      marketHistory.open();
    }),
    onNew: () => {
      location.hash = "tasks";
      if (current && !current.templateId) openMarketPublisher(null, true);
    }
  });
  window.addEventListener("hashchange", () => {
    showPage();
    if (location.hash === "#groups" && !busy) perform(loadTasks);
    if (location.hash === "#templates" && !busy) perform(loadTemplates);
  });
  showPage();
  loadTasks();
})();
