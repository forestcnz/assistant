package com.forest.android.assistant.core.engine

/** Additional public script helpers kept separate from the core runtime prelude. */
internal object ScriptApiExtensions {
    val PRELUDE = """
// ==================== Extended image and OCR APIs ====================
function __ocrFindAny(image, texts, options) {
    var list = [];
    if (texts && typeof texts.length === 'number' && typeof texts !== 'string') {
        for (var i = 0; i < texts.length; i++) {
            if (texts[i] !== null && texts[i] !== undefined) list.push(String(texts[i]));
        }
    }
    if (!list.length) return { value: null, error: 'invalid_query' };
    if (options && options.regions !== undefined && options.region !== undefined) {
        return { value: null, error: 'invalid_region' };
    }
    var regions;
    if (options && options.regions !== undefined) {
        if (!options.regions || typeof options.regions.length !== 'number' ||
            typeof options.regions === 'string' || options.regions.length === 0) {
            return { value: null, error: 'invalid_region' };
        }
        regions = options.regions;
    } else {
        regions = [options && options.region ? options.region : null];
    }
    for (var r = 0; r < regions.length; r++) {
        var region = regions[r];
        if (region !== null && region !== undefined &&
            (typeof region.length !== 'number' || typeof region === 'string' || region.length < 2)) {
            return { value: null, error: 'invalid_region' };
        }
        if (region) for (var j = 0; j < Math.min(region.length, 4); j++) {
            if (typeof region[j] !== 'number' || !isFinite(region[j])) {
                return { value: null, error: 'invalid_region' };
            }
        }
        var response = __ocr_find_any_checked(
            __img(image), list,
            region && region.length > 0 ? region[0] : -1,
            region && region.length > 1 ? region[1] : -1,
            region && region.length > 2 ? region[2] : -1,
            region && region.length > 3 ? region[3] : -1
        );
        if (response[0] === 'ocr_error' || response[0] === 'invalid_image') {
            return { value: null, error: response[0] };
        }
        if (response[0] === 'matched') {
            var item = __ocrItem(response[1]);
            item.matched = response[1][6];
            item.regionIndex = options && options.regions !== undefined ? r : -1;
            return { value: item, error: null };
        }
    }
    return { value: null, error: null };
}

// Find any keyword across ordered regions. Each region is read from the same Image.
ocr.findTextAny = function(image, texts, options) {
    var found = __ocrFindAny(image, texts, options);
    return found.value;
};

images.width = function(image) { return __img_width(__img(image)); };
images.height = function(image) { return __img_height(__img(image)); };

images.resize = function(image, width, height, options) {
    options = options || {};
    var filter = options.filter === undefined ? true : !!options.filter;
    var id = __img_resize(__img(image), width, height, filter);
    return __wrapImage(id);
};
images.matchTemplate = function(image, tpl, options) {
    options = options || {};
    var owned = typeof tpl === 'string';
    var template = owned ? images.read(tpl) : tpl;
    if (!template) return [];
    try {
        var r = __regionArgs(options);
        var raw = __img_match_details(__img(image), __img(template),
            __opt(options, 'threshold', 0.9), r[0], r[1], r[2], r[3], __opt(options, 'max', 5), __opt(options, 'scales', [1]));
        var out = [];
        if (raw) for (var i = 0; i < raw.length; i++) {
            var m = raw[i];
            out.push({ x: m[0], y: m[1], score: m[2],
                bounds: { left: m[3], top: m[4], right: m[5], bottom: m[6] } });
        }
        return out;
    } finally {
        if (owned) images.release(template);
    }
};
images.findImageDetails = function(image, tpl, options) {
    var one = {};
    options = options || {};
    for (var key in options) if (Object.prototype.hasOwnProperty.call(options, key)) one[key] = options[key];
    one.max = 1;
    var matches = images.matchTemplate(image, tpl, one);
    return matches.length ? matches[0] : null;
};
""".trimIndent()
}
