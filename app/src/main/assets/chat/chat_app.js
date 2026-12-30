/**
 * Smath v4.0 Single-WebView Chat Viewport App.
 * - Windowed initial mount + scroll-up prepend with exact anchor preservation
 * - Incremental DOM diffing on finalized messages
 * - Streaming incremental block rendering (frozen prefix untouched, rAF-coalesced)
 * - Full Smath feature parity: reasoning, tools (Lean/Paint/JSON), special blocks (Paint/Calc/LinAlg),
 *   attachments (images/files/@contexts), citations, errors, compression divider, copy/edit/retry/regenerate.
 */
(function (global) {
    'use strict';

    var INITIAL_WINDOW = 36;
    var PREPEND_BATCH = 24;

    var scroller = document.getElementById('chat-scroller');
    var column = document.getElementById('chat-column');
    var historyLoader = document.getElementById('history-loader');
    var loadEarlierBtn = document.getElementById('load-earlier-btn');
    var messagesRoot = document.getElementById('messages-root');
    var streamingRoot = document.getElementById('streaming-root');
    var disclaimerEl = document.getElementById('disclaimer');

    var esc = global.SmathMarkdown.escapeHtml;

    // Inline SVG glyphs (no icon font dependency)
    var SVG = {
        sparkle: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M19 9l1.25-2.75L23 5l-2.75-1.25L19 1l-1.25 2.75L15 5l2.75 1.25L19 9zm-7.5.5L9 4 6.5 9.5 1 12l5.5 2.5L9 20l2.5-5.5L17 12l-5.5-2.5zM19 15l-1.25 2.75L15 19l2.75 1.25L19 23l1.25-2.75L23 19l-2.75-1.25L19 15z"/></svg>',
        brain: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M13 8.57c-.79 0-1.43.64-1.43 1.43s.64 1.43 1.43 1.43 1.43-.64 1.43-1.43-.64-1.43-1.43-1.43z"/><path d="M13 3C9.25 3 6.2 5.94 6.02 9.64L4.1 12.2c-.25.33-.01.8.4.8H6v3c0 1.1.9 2 2 2h1v3h7v-4.68c2.36-1.12 4-3.53 4-6.32 0-3.87-3.13-7-7-7zm3 7c0 .13-.01.26-.02.39l.83.66c.08.06.1.16.05.25l-.8 1.39c-.05.09-.16.12-.24.09l-.99-.4c-.21.16-.43.29-.67.39L14 13.83c-.01.1-.1.17-.2.17h-1.6c-.1 0-.18-.07-.2-.17l-.15-1.06c-.25-.1-.47-.23-.68-.39l-.99.4c-.09.03-.2 0-.25-.09l-.8-1.39c-.05-.08-.03-.19.05-.25l.84-.66c-.01-.13-.02-.26-.02-.39 0-.13.01-.26.02-.39l-.83-.66c-.08-.06-.1-.16-.05-.25l.8-1.39c.05-.09.16-.12.24-.09l.99.4c.21-.16.43-.29.67-.39L12 6.17c.02-.1.1-.17.2-.17h1.6c.1 0 .18.07.2.17l.15 1.06c.24.1.46.23.67.39l.99-.4c.09-.03.2 0 .24.09l.8 1.39c.05.09.03.19-.05.25l-.83.66c.02.13.03.26.03.39z"/></svg>',
        expandMore: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M16.59 8.59L12 13.17 7.41 8.59 6 10l6 6 6-6z"/></svg>',
        expandLess: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 8l-6 6 1.41 1.41L12 10.83l4.59 4.58L18 14z"/></svg>',
        check: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-2 15l-5-5 1.41-1.41L10 14.17l7.59-7.59L19 8l-9 9z"/></svg>',
        error: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M11 15h2v2h-2zm0-8h2v6h-2zm.99-5C6.47 2 2 6.48 2 12s4.47 10 9.99 10C17.52 22 22 17.52 22 12S17.52 2 11.99 2zM12 20c-4.42 0-8-3.58-8-8s3.58-8 8-8 8 3.58 8 8-3.58 8-8 8z"/></svg>',
        copy: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z"/></svg>',
        edit: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04a1.003 1.003 0 000-1.42l-2.34-2.34a1.003 1.003 0 00-1.42 0l-1.83 1.83 3.75 3.75 1.84-1.82z"/></svg>',
        refresh: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M17.65 6.35A7.958 7.958 0 0012 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08A5.99 5.99 0 0112 18c-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z"/></svg>',
        globe: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-1 17.93c-3.95-.49-7-3.85-7-7.93 0-.62.08-1.21.21-1.79L9 15v1c0 1.1.9 2 2 2v1.93zm6.9-2.54c-.26-.81-1-1.39-1.9-1.39h-1v-3c0-.55-.45-1-1-1H8v-2h2c.55 0 1-.45 1-1V7h2c1.1 0 2-.9 2-2v-.41c2.93 1.19 5 4.06 5 7.41 0 2.08-.8 3.97-2.1 5.39z"/></svg>',
        open: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M19 19H5V5h7V3H5a2 2 0 00-2 2v14a2 2 0 002 2h14c1.1 0 2-.9 2-2v-7h-2v7zM14 3v2h3.59l-9.83 9.83 1.41 1.41L19 6.41V10h2V3h-7z"/></svg>',
        reset: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 8c-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4-1.79-4-4-4zm-7 7H3v4c0 1.1.9 2 2 2h4v-2H5v-4zM5 5h4V3H5c-1.1 0-2 .9-2 2v4h2V5zm14-2h-4v2h4v4h2V5c0-1.1-.9-2-2-2zm0 16h-4v2h4c1.1 0 2-.9 2-2v-4h-2v4z"/></svg>',
        code: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M9.4 16.6L4.8 12l4.6-4.6L8 6l-6 6 6 6 1.4-1.4zm5.2 0l4.6-4.6-4.6-4.6L16 6l6 6-6 6-1.4-1.4z"/></svg>',
        calc: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M19 3H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-5.97 4.06L14.09 6l1.41 1.41L16.91 6l1.06 1.06-1.41 1.41 1.41 1.41-1.06 1.06-1.41-1.4-1.41 1.41-1.06-1.06 1.41-1.41-1.41-1.42zm-6.78.66h5v1.5h-5v-1.5zM11.5 16h-2v2H8v-2H6v-1.5h2v-2h1.5v2h2V16zm6.5 1.25h-5v-1.5h5v1.5zm0-2.5h-5v-1.5h5v1.5z"/></svg>',
        fn: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M18 4H6v2l6.5 6L6 18v2h12v-3h-7l5-5-5-5h7z"/></svg>'
    };

    function bridgeCall(method) {
        try {
            var b = global.SmathChatBridge;
            if (b && typeof b[method] === 'function') {
                b[method].apply(b, Array.prototype.slice.call(arguments, 1));
            }
        } catch (e) {}
    }

    function formatDuration(ms) {
        if (!ms || ms <= 0) return '0s';
        if (ms < 1000) return ms + 'ms';
        if (ms < 10000) return (ms / 1000).toFixed(1) + 's';
        return Math.floor(ms / 1000) + 's';
    }

    var state = {
        conversationId: null,
        messages: [],
        compressedUpToMessageId: null,
        streaming: null,
        windowStart: 0,
        mounted: new Map(), // messageId -> record
        thinkingExpanded: Object.create(null), // messageId -> boolean
        toolExpanded: Object.create(null), // key -> boolean
        rawErrorExpanded: Object.create(null), // messageId -> boolean
        paintRegistry: Object.create(null), // paintKey -> { widget, source, docEl, errorsEl }
        streamView: null,
        streamTimer: null,
        pendingStreamPayload: null,
        streamRaf: false,
        loadingOlder: false
    };

    var scrollManager = new global.SmathScroll.ChatScrollManager(scroller, column, {
        onCanScrollForward: function (canForward) {
            bridgeCall('onScrollState', !!canForward);
        },
        onNearTop: function () {
            prependEarlierBatch();
        }
    });

    loadEarlierBtn.addEventListener('click', function () {
        prependEarlierBatch();
    });

    function updateHistoryLoader() {
        if (state.windowStart > 0) {
            historyLoader.style.display = 'flex';
            loadEarlierBtn.textContent = '加载更早消息（还有 ' + state.windowStart + ' 条）';
        } else {
            historyLoader.style.display = 'none';
        }
    }

    function updateDisclaimer() {
        var visible = state.messages.length > 0 || state.streaming !== null;
        disclaimerEl.style.display = visible ? 'block' : 'none';
    }

    // ---- Segment Rendering (Markdown + Paint + Calc + LinAlg) ----
    function buildSpecialSegments(container, segments, streaming, ownerKey, paintWidgetsOut) {
        container.innerHTML = '';
        if (!segments || !segments.length) return;
        for (var i = 0; i < segments.length; i++) {
            var seg = segments[i];
            if (seg.type === 'markdown') {
                var mdView = new global.SmathMarkdown.IncrementalMarkdownView(container);
                mdView.update(seg.text || '', streaming);
            } else if (seg.type === 'paint') {
                container.appendChild(createPaintCard(seg, ownerKey + ':p' + i, streaming, paintWidgetsOut));
            } else if (seg.type === 'calc') {
                container.appendChild(createCalcCard(seg));
            } else if (seg.type === 'linalg') {
                container.appendChild(createLinalgCard(seg));
            }
        }
    }

    function createPaintCard(seg, paintKey, streaming, paintWidgetsOut) {
        var card = document.createElement('div');
        card.className = 'paint-card';
        var complete = !!(seg.closed && !streaming);

        var header = document.createElement('div');
        header.className = 'paint-header';
        header.innerHTML =
            '<span class="paint-title">绘图</span>' +
            (complete ? '<span class="paint-hint">拖动画布 · 双指缩放</span>' : '<span class="paint-hint"></span>') +
            '<button type="button" class="icon-btn-sm" data-action="paint-reset" data-paint-key="' + esc(paintKey) + '" title="恢复默认位置">' + SVG.reset + '</button>' +
            '<button type="button" class="icon-btn-sm" data-action="paint-edit" data-paint-key="' + esc(paintKey) + '" title="查看或修改绘图命令">' + SVG.code + '</button>';
        card.appendChild(header);

        var bodyHost = document.createElement('div');
        card.appendChild(bodyHost);

        var errHost = document.createElement('div');
        errHost.className = 'paint-errors';
        card.appendChild(errHost);

        function mountPaint(doc, sourceText) {
            bodyHost.innerHTML = '';
            errHost.innerHTML = '';
            if (!complete || !doc) {
                bodyHost.innerHTML = '<div class="pending-card"><span class="spinner"></span><span>正在绘制图像…</span></div>';
                errHost.style.display = 'none';
                state.paintRegistry[paintKey] = { widget: null, source: sourceText || '', mount: mountPaint };
                return;
            }
            var wrap = document.createElement('div');
            wrap.className = 'paint-canvas-wrap';
            var canvas = document.createElement('canvas');
            canvas.className = 'paint-canvas';
            wrap.appendChild(canvas);
            bodyHost.appendChild(wrap);
            var widget = new global.SmathPaint.PaintCanvasWidget(canvas, doc);
            if (paintWidgetsOut) paintWidgetsOut.push(widget);
            state.paintRegistry[paintKey] = { widget: widget, source: sourceText || '', mount: mountPaint };

            var errs = doc.errors || [];
            var warns = doc.warnings || [];
            if (!errs.length && !warns.length) {
                errHost.style.display = 'none';
            } else {
                errHost.style.display = 'flex';
                for (var e = 0; e < Math.min(4, errs.length); e++) {
                    var el = document.createElement('div');
                    el.className = 'paint-err-line';
                    el.textContent = '第' + errs[e].line + '行第' + errs[e].column + '列：' + errs[e].message;
                    errHost.appendChild(el);
                }
                if (errs.length > 4) {
                    var moreE = document.createElement('div');
                    moreE.className = 'paint-err-line';
                    moreE.textContent = '还有 ' + (errs.length - 4) + ' 个绘图错误';
                    errHost.appendChild(moreE);
                }
                for (var w = 0; w < Math.min(3, warns.length); w++) {
                    var wl = document.createElement('div');
                    wl.className = 'paint-warn-line';
                    wl.textContent = '第' + warns[w].line + '行第' + warns[w].column + '列：' + warns[w].message;
                    errHost.appendChild(wl);
                }
            }
        }

        mountPaint(seg.paintDoc || null, seg.source || '');
        return card;
    }

    function createCalcCard(seg) {
        if (!seg.closed) {
            var p = document.createElement('div');
            p.className = 'pending-card';
            p.innerHTML = '<span class="spinner"></span><span>正在计算…</span>';
            return p;
        }
        var card = document.createElement('div');
        card.className = 'calc-card';
        var copyVal = seg.value || '';
        card.innerHTML =
            '<div class="calc-head">' + SVG.calc + '<span class="calc-title">计算器</span>' +
            '<button type="button" class="icon-btn-sm" data-action="copy-raw" title="复制结果">' + SVG.copy + '</button></div>' +
            '<div class="calc-expr">' + esc(seg.expression || '') + '</div>' +
            (seg.error
                ? '<div class="calc-err">' + esc(seg.error) + '</div>'
                : '<div class="calc-value">' + esc(copyVal) + '</div>');
        var btn = card.querySelector('[data-action="copy-raw"]');
        if (btn) btn._copyText = copyVal;
        return card;
    }

    function createLinalgCard(seg) {
        if (!seg.closed) {
            var p = document.createElement('div');
            p.className = 'pending-card';
            p.innerHTML = '<span class="spinner"></span><span>正在做符号计算…</span>';
            return p;
        }
        var card = document.createElement('div');
        card.className = 'calc-card';
        card.innerHTML =
            '<div class="calc-head">' + SVG.fn + '<span class="calc-title">线性代数计算器</span>' +
            '<button type="button" class="icon-btn-sm" data-action="copy-raw" title="复制结果">' + SVG.copy + '</button></div>';
        var btn = card.querySelector('[data-action="copy-raw"]');
        if (btn) btn._copyText = seg.copyText || '';
        var body = document.createElement('div');
        if (seg.previewMarkdown) {
            var mdView = new global.SmathMarkdown.IncrementalMarkdownView(body);
            mdView.update(seg.previewMarkdown, false);
        } else {
            body.className = 'calc-expr';
            body.textContent = '没有读到有效命令';
        }
        card.appendChild(body);
        return card;
    }

    // ---- Tool Trace List ----
    function buildToolList(traces, ownerKey, paintWidgetsOut) {
        var wrap = document.createElement('div');
        wrap.className = 'tool-list';
        for (var i = 0; i < traces.length; i++) {
            var t = traces[i];
            var key = ownerKey + ':tool:' + (t.id || (t.name + '-' + i));
            wrap.appendChild(createToolCard(t, key, paintWidgetsOut));
        }
        return wrap;
    }

    function createToolCard(t, key, paintWidgetsOut) {
        var expanded = !!state.toolExpanded[key];
        var card = document.createElement('div');
        card.className = 'tool-card';
        card.setAttribute('data-tool-key', key);

        var title = t.label || t.name || '工具调用';
        var statusHtml = t.running
            ? '<span class="spinner"></span>'
            : (t.ok ? '<span class="tool-status-icon ok">' + SVG.check + '</span>' : '<span class="tool-status-icon err">' + SVG.error + '</span>');
        var elapsedText = t.running ? '运行中' : (t.elapsedMs > 0 ? formatDuration(t.elapsedMs) : (t.ok ? '成功' : '失败'));
        var elapsedClass = 'tool-elapsed' + (t.running ? ' running' : (t.ok ? '' : ' err'));

        var header = document.createElement('div');
        header.className = 'tool-header';
        header.innerHTML =
            statusHtml +
            '<div class="tool-main"><div class="tool-title">' + esc(title) + '</div>' +
            (!expanded && t.detail ? '<div class="tool-detail">' + esc(t.detail) + '</div>' : '') +
            '</div>' +
            '<span class="' + elapsedClass + '">' + esc(elapsedText) + '</span>' +
            '<button type="button" class="tool-expand-btn" data-action="toggle-tool" data-tool-key="' + esc(key) + '">' +
            (expanded ? SVG.expandLess : SVG.expandMore) + '</button>';
        card.appendChild(header);

        var body = document.createElement('div');
        body.className = 'tool-body';
        body.style.display = expanded ? 'flex' : 'none';
        if (expanded) {
            populateToolBody(body, t, paintWidgetsOut);
        }
        card._toolData = t;
        card._toolBody = body;
        card._toolDetailEl = header.querySelector('.tool-detail');
        card._toolBtn = header.querySelector('.tool-expand-btn');
        card._toolMain = header.querySelector('.tool-main');
        card._paintWidgetsOut = paintWidgetsOut;
        card.appendChild(body);
        return card;
    }

    function populateToolBody(body, t, paintWidgetsOut) {
        body.innerHTML = '';
        if (t.isLean) {
            body.appendChild(createToolDoc('Lean 请求文档', t.leanCode || t.arguments || '无代码参数'));
            body.appendChild(createToolDoc('Lean 输出文档', t.result || (t.running ? '正在编译…' : '无输出')));
        } else {
            if (t.paintDoc) {
                var pTitle = document.createElement('div');
                pTitle.className = 'tool-doc-title';
                pTitle.textContent = '绘图预览';
                body.appendChild(pTitle);
                var canvas = document.createElement('canvas');
                canvas.className = 'paint-canvas';
                body.appendChild(canvas);
                var w = new global.SmathPaint.PaintCanvasWidget(canvas, t.paintDoc);
                if (paintWidgetsOut) paintWidgetsOut.push(w);
                var errs = t.paintDoc.errors || [];
                for (var e = 0; e < Math.min(3, errs.length); e++) {
                    var el = document.createElement('div');
                    el.className = 'paint-err-line';
                    el.style.fontSize = '11.5px';
                    el.textContent = '第' + errs[e].line + '行第' + errs[e].column + '列：' + errs[e].message;
                    body.appendChild(el);
                }
            }
            if (t.prettyArgs) {
                body.appendChild(createToolDoc('参数', t.prettyArgs));
            }
            body.appendChild(createToolDoc('结果', t.result || (t.running ? '正在执行…' : (t.detail || '无文本输出'))));
        }
    }

    function createToolDoc(title, text) {
        var box = document.createElement('div');
        box.innerHTML =
            '<div class="tool-doc-head"><span class="tool-doc-title">' + esc(title) + '</span>' +
            '<button type="button" class="icon-btn-sm" data-action="copy-raw" title="复制">' + SVG.copy + '</button></div>' +
            '<pre class="tool-doc-pre">' + esc(text) + '</pre>';
        var btn = box.querySelector('[data-action="copy-raw"]');
        if (btn) btn._copyText = text;
        return box;
    }

    // ---- Reasoning Block ----
    function createReasoningBlock(ownerId, reasoningText, elapsedMs, active, segments, paintWidgetsOut) {
        var expanded = !!state.thinkingExpanded[ownerId];
        var block = document.createElement('div');
        block.className = 'reasoning-block' + (expanded ? ' expanded' : '');
        block.setAttribute('data-reasoning-owner', ownerId);

        var header = document.createElement('div');
        header.className = 'reasoning-header';
        header.innerHTML =
            '<span class="reasoning-icon">' + (active ? '<span class="spinner"></span>' : SVG.brain) + '</span>' +
            '<span class="reasoning-title">' + (active ? '正在思考' : '思考过程') + '</span>' +
            '<span class="reasoning-duration">' + (elapsedMs > 0 ? esc(formatDuration(elapsedMs)) : '') + '</span>' +
            '<span class="reasoning-spacer"></span>' +
            '<button type="button" class="reasoning-toggle" data-action="toggle-reasoning" data-owner="' + esc(ownerId) + '">' +
            '<span>' + (expanded ? '收起' : '展开') + '</span>' +
            (expanded ? SVG.expandLess : SVG.expandMore) + '</button>';
        block.appendChild(header);

        var preview = document.createElement('div');
        preview.className = 'reasoning-preview' + (active ? ' streaming' : '');
        var lastLine = global.SmathMarkdown.extractLastReasoningLine(reasoningText);
        preview.textContent = lastLine;
        preview.style.display = (!expanded && lastLine) ? 'block' : 'none';
        block.appendChild(preview);

        var bodyWrap = document.createElement('div');
        bodyWrap.className = 'reasoning-body';
        bodyWrap.style.display = expanded ? 'block' : 'none';
        var bodyContent = document.createElement('div');
        bodyContent.className = 'md-container';
        bodyWrap.appendChild(bodyContent);
        block.appendChild(bodyWrap);

        var renderer = null;
        if (expanded) {
            if (segments && segments.length > 0 && !(segments.length === 1 && segments[0].type === 'markdown')) {
                buildSpecialSegments(bodyContent, segments, active, ownerId + ':reason', paintWidgetsOut);
            } else {
                renderer = new global.SmathMarkdown.IncrementalMarkdownView(bodyContent);
                renderer.update(reasoningText, active);
            }
        }

        block._reasoningData = {
            ownerId: ownerId,
            text: reasoningText,
            segments: segments,
            active: active,
            rendered: expanded,
            renderer: renderer,
            previewEl: preview,
            bodyWrap: bodyWrap,
            bodyContent: bodyContent,
            durationEl: header.querySelector('.reasoning-duration'),
            toggleBtn: header.querySelector('.reasoning-toggle'),
            paintWidgetsOut: paintWidgetsOut
        };
        return block;
    }

    // ---- Build One Message Row ----
    function buildMessageRow(msg) {
        var row = document.createElement('div');
        row.className = 'msg-row finalized';
        row.setAttribute('data-msg-id', msg.id);
        var paintWidgets = [];

        if (msg.role === 'user') {
            var wrap = document.createElement('div');
            wrap.className = 'user-row';

            var meta = document.createElement('div');
            meta.className = 'user-meta';
            meta.textContent = '你 · ' + (msg.timeLabel || '');
            wrap.appendChild(meta);

            var stack = document.createElement('div');
            stack.className = 'user-stack';

            if (msg.contexts && msg.contexts.length) {
                var ctx = document.createElement('div');
                ctx.className = 'user-contexts';
                ctx.textContent = msg.contexts.map(function (c) { return '@' + (c.title || '上下文'); }).join('  ');
                stack.appendChild(ctx);
            }

            if (msg.images && msg.images.length) {
                var imgStrip = document.createElement('div');
                imgStrip.className = 'media-strip';
                for (var i = 0; i < msg.images.length; i++) {
                    var im = msg.images[i];
                    var imgEl = document.createElement('img');
                    imgEl.className = 'user-thumb';
                    imgEl.loading = 'lazy';
                    imgEl.decoding = 'async';
                    imgEl.src = im.url;
                    imgEl.alt = '上传的图片，点击预览';
                    imgEl.setAttribute('data-action', 'preview-image');
                    imgEl.setAttribute('data-path', im.path);
                    imgStrip.appendChild(imgEl);
                }
                stack.appendChild(imgStrip);
            }

            if (msg.files && msg.files.length) {
                var fileStrip = document.createElement('div');
                fileStrip.className = 'media-strip';
                for (var f = 0; f < msg.files.length; f++) {
                    var file = msg.files[f];
                    var chip = document.createElement('button');
                    chip.type = 'button';
                    chip.className = 'file-chip';
                    chip.setAttribute('data-action', 'preview-file');
                    chip.setAttribute('data-msg-id', msg.id);
                    chip.setAttribute('data-file-id', file.id);
                    chip.innerHTML =
                        '<span class="file-badge">' + esc(file.badge || 'FILE') + '</span>' +
                        '<div class="file-info"><div class="file-name">' + esc(file.name) + '</div>' +
                        '<div class="file-size">' + esc(file.sizeLabel || '') + (file.truncated ? ' · 已截断' : '') + '</div></div>';
                    fileStrip.appendChild(chip);
                }
                stack.appendChild(fileStrip);
            }

            if (msg.content && msg.content.trim()) {
                var bubble = document.createElement('div');
                bubble.className = 'user-bubble';
                bubble.textContent = msg.content;
                stack.appendChild(bubble);
            }

            if ((msg.content && msg.content.trim()) || msg.canEdit) {
                var actions = document.createElement('div');
                actions.className = 'msg-actions';
                if (msg.content && msg.content.trim()) {
                    var cp = document.createElement('button');
                    cp.type = 'button';
                    cp.className = 'action-btn';
                    cp.setAttribute('data-action', 'copy-raw');
                    cp.innerHTML = SVG.copy + '<span>复制</span>';
                    cp._copyText = msg.content;
                    actions.appendChild(cp);
                }
                if (msg.canEdit) {
                    var ed = document.createElement('button');
                    ed.type = 'button';
                    ed.className = 'action-btn';
                    ed.setAttribute('data-action', 'edit-msg');
                    ed.setAttribute('data-msg-id', msg.id);
                    ed.innerHTML = SVG.edit + '<span>修改</span>';
                    actions.appendChild(ed);
                }
                stack.appendChild(actions);
            }

            wrap.appendChild(stack);
            row.appendChild(wrap);
        } else {
            var aWrap = document.createElement('div');
            aWrap.className = 'assistant-row';

            var head = document.createElement('div');
            head.className = 'assistant-header';
            head.innerHTML =
                '<span class="assistant-avatar">' + SVG.sparkle + '</span>' +
                '<span class="assistant-name">Smath</span>' +
                '<span class="assistant-sub">' + esc(msg.timeLabel || '') + '</span>';
            aWrap.appendChild(head);

            if (msg.reasoning && msg.reasoning.trim()) {
                aWrap.appendChild(createReasoningBlock(msg.id, msg.reasoning, msg.thinkingMs || 0, false, msg.reasoningSegments, paintWidgets));
            }

            if (msg.toolTrace && msg.toolTrace.length) {
                aWrap.appendChild(buildToolList(msg.toolTrace, msg.id, paintWidgets));
            }

            if (msg.notice && msg.notice.trim()) {
                aWrap.appendChild(createNoticeBanner(msg.notice));
            }

            if (msg.segments && msg.segments.length) {
                var bodyContainer = document.createElement('div');
                bodyContainer.className = 'md-container';
                bodyContainer.style.marginTop = '4px';
                buildSpecialSegments(bodyContainer, msg.segments, false, msg.id, paintWidgets);
                aWrap.appendChild(bodyContainer);
            }

            if (msg.citations && msg.citations.length) {
                aWrap.appendChild(createCitationsCard(msg.citations));
            }

            if (msg.error) {
                aWrap.appendChild(createErrorCard(msg.id, msg.error, !!msg.canRetry));
            }

            if ((msg.content && msg.content.trim()) || msg.canRegenerate) {
                var aActions = document.createElement('div');
                aActions.className = 'msg-actions';
                if (msg.content && msg.content.trim()) {
                    var acp = document.createElement('button');
                    acp.type = 'button';
                    acp.className = 'action-btn';
                    acp.setAttribute('data-action', 'copy-raw');
                    acp.innerHTML = SVG.copy + '<span>复制</span>';
                    acp._copyText = msg.content;
                    aActions.appendChild(acp);
                }
                if (msg.canRegenerate) {
                    var regen = document.createElement('button');
                    regen.type = 'button';
                    regen.className = 'action-btn';
                    regen.setAttribute('data-action', 'regenerate');
                    regen.innerHTML = SVG.refresh + '<span>重新生成</span>';
                    aActions.appendChild(regen);
                }
                aWrap.appendChild(aActions);
            }
            row.appendChild(aWrap);
        }

        if (state.compressedUpToMessageId && msg.id === state.compressedUpToMessageId) {
            var div = document.createElement('div');
            div.className = 'compression-divider';
            div.setAttribute('data-action', 'view-summary');
            div.innerHTML = '<span class="compression-line"></span><span class="compression-label">以上历史已压缩 · 点击查看摘要</span><span class="compression-line"></span>';
            row.appendChild(div);
        }

        return { el: row, sig: msg.sig, paintWidgets: paintWidgets };
    }

    function createNoticeBanner(notice) {
        var failure = notice.indexOf('联网搜索未完成') === 0;
        var search = notice.indexOf('已联网搜索') === 0;
        var el = document.createElement('div');
        el.className = 'notice-banner' + (failure ? ' failure' : (search ? ' search' : ''));
        el.innerHTML = (failure ? SVG.error : SVG.globe) + '<span>' + esc(notice) + '</span>';
        return el;
    }

    function createCitationsCard(citations) {
        var card = document.createElement('div');
        card.className = 'citations-card';
        var html = '<div class="citations-title">参考来源 · ' + citations.length + '</div>';
        for (var i = 0; i < citations.length; i++) {
            var c = citations[i];
            var meta = [c.site, c.date].filter(Boolean).join(' · ');
            html +=
                '<div class="citation-item" data-action="open-url" data-url="' + esc(c.url || '') + '">' +
                '<span class="citation-idx">' + (i + 1) + '</span>' +
                '<div class="citation-body"><div class="citation-name">' + esc(c.title || c.url || '') + '</div>' +
                (meta ? '<div class="citation-meta">' + esc(meta) + '</div>' : '') +
                '</div><span class="citation-ext">' + SVG.open + '</span></div>';
        }
        card.innerHTML = html;
        return card;
    }

    function createErrorCard(msgId, err, canRetry) {
        var showRaw = !!state.rawErrorExpanded[msgId];
        var card = document.createElement('div');
        card.className = 'error-card';
        card.innerHTML =
            '<div class="error-head">' + SVG.error +
            '<span class="error-label">' + esc(err.label || '请求失败') + '</span>' +
            (err.code > 0 ? '<span class="error-code">HTTP ' + err.code + '</span>' : '') +
            '</div>' +
            (err.summary ? '<div class="error-text">' + esc(err.summary) + '</div>' : '') +
            (err.detail ? '<div class="error-text">' + esc(err.detail) + '</div>' : '') +
            '<div class="msg-actions">' +
            (canRetry ? '<button type="button" class="action-btn" data-action="retry">' + SVG.refresh + '<span>重试</span></button>' : '') +
            (err.raw ? '<button type="button" class="action-btn" data-action="toggle-raw-error" data-msg-id="' + esc(msgId) + '">' + (showRaw ? '收起原始错误' : '原始错误') + '</button>' : '') +
            '</div>' +
            (err.raw ? '<pre class="error-raw" style="display:' + (showRaw ? 'block' : 'none') + '">' + esc(err.raw) + '</pre>' : '');
        return card;
    }

    function destroyRecord(rec) {
        if (!rec) return;
        if (rec.paintWidgets) {
            for (var i = 0; i < rec.paintWidgets.length; i++) {
                rec.paintWidgets[i].destroy();
            }
        }
    }

    function clearMounted() {
        state.mounted.forEach(destroyRecord);
        state.mounted.clear();
        state.paintRegistry = Object.create(null);
        messagesRoot.innerHTML = '';
    }

    function mountWindow(startIdx) {
        clearMounted();
        state.windowStart = Math.max(0, startIdx);
        var frag = document.createDocumentFragment();
        for (var i = state.windowStart; i < state.messages.length; i++) {
            var msg = state.messages[i];
            var rec = buildMessageRow(msg);
            state.mounted.set(msg.id, rec);
            frag.appendChild(rec.el);
        }
        messagesRoot.appendChild(frag);
        updateHistoryLoader();
    }

    function prependEarlierBatch(targetStart) {
        if (state.loadingOlder || state.windowStart <= 0) return;
        state.loadingOlder = true;
        var nextStart = typeof targetStart === 'number'
            ? Math.max(0, Math.min(state.windowStart, targetStart))
            : Math.max(0, state.windowStart - PREPEND_BATCH);
        if (nextStart === state.windowStart) {
            state.loadingOlder = false;
            return;
        }
        var oldStart = state.windowStart;
        scrollManager.preservePrependAnchor(function () {
            var frag = document.createDocumentFragment();
            for (var i = nextStart; i < oldStart; i++) {
                var msg = state.messages[i];
                var rec = buildMessageRow(msg);
                state.mounted.set(msg.id, rec);
                frag.appendChild(rec.el);
            }
            messagesRoot.insertBefore(frag, messagesRoot.firstChild);
            state.windowStart = nextStart;
            updateHistoryLoader();
        });
        state.loadingOlder = false;
    }

    // ---- Incremental Diff for Finalized Messages ----
    function syncMessages(payload) {
        var convId = payload.conversationId || null;
        var nextMsgs = payload.messages || [];
        var compId = payload.compressedUpToMessageId || null;
        var convChanged = convId !== state.conversationId;
        var compChanged = compId !== state.compressedUpToMessageId;

        state.compressedUpToMessageId = compId;
        state.messages = nextMsgs;

        if (convChanged) {
            state.conversationId = convId;
            state.thinkingExpanded = Object.create(null);
            state.toolExpanded = Object.create(null);
            state.rawErrorExpanded = Object.create(null);
            clearStreaming();
            mountWindow(Math.max(0, nextMsgs.length - INITIAL_WINDOW));
            updateDisclaimer();
            scrollManager.requestStick();
            return;
        }

        // Same conversation: reconcile mounted window incrementally
        if (state.windowStart > nextMsgs.length) {
            mountWindow(Math.max(0, nextMsgs.length - INITIAL_WINDOW));
            updateDisclaimer();
            scrollManager.onContentGrowth();
            return;
        }

        var nextVisible = nextMsgs.slice(state.windowStart);
        var nextIds = new Set();
        for (var k = 0; k < nextVisible.length; k++) nextIds.add(nextVisible[k].id);

        // Remove deleted / truncated rows
        state.mounted.forEach(function (rec, id) {
            if (!nextIds.has(id)) {
                destroyRecord(rec);
                if (rec.el.parentNode) rec.el.parentNode.removeChild(rec.el);
                state.mounted.delete(id);
            }
        });

        // If streaming just finalized into a real message, transfer expanded reasoning state BEFORE building row
        if (state.streaming && nextIds.has(state.streaming.messageId)) {
            if (state.thinkingExpanded['__streaming__'] !== undefined) {
                state.thinkingExpanded[state.streaming.messageId] = state.thinkingExpanded['__streaming__'];
            }
            clearStreaming();
        }

        // Append or update only changed rows
        var prevNode = null;
        for (var i = 0; i < nextVisible.length; i++) {
            var msg = nextVisible[i];
            var existing = state.mounted.get(msg.id);
            var needsRebuild = !existing || existing.sig !== msg.sig ||
                (compChanged && (msg.id === compId || (existing.el.querySelector('.compression-divider') !== null)));
            if (needsRebuild) {
                var fresh = buildMessageRow(msg);
                if (existing) {
                    destroyRecord(existing);
                    if (existing.el.parentNode === messagesRoot) {
                        messagesRoot.replaceChild(fresh.el, existing.el);
                    } else {
                        insertAfter(messagesRoot, fresh.el, prevNode);
                    }
                } else {
                    insertAfter(messagesRoot, fresh.el, prevNode);
                }
                state.mounted.set(msg.id, fresh);
                prevNode = fresh.el;
            } else {
                // Keep untouched DOM node!
                if (prevNode === null && existing.el !== messagesRoot.firstChild) {
                    messagesRoot.insertBefore(existing.el, messagesRoot.firstChild);
                } else if (prevNode !== null && prevNode.nextSibling !== existing.el) {
                    insertAfter(messagesRoot, existing.el, prevNode);
                }
                prevNode = existing.el;
            }
        }

        updateHistoryLoader();
        updateDisclaimer();
        scrollManager.onContentGrowth();
    }

    function insertAfter(parent, node, refNode) {
        if (!refNode) parent.insertBefore(node, parent.firstChild);
        else parent.insertBefore(node, refNode.nextSibling);
    }

    // ---- Streaming Slot (rAF-coalesced Incremental Rendering) ----
    function clearStreaming() {
        state.streaming = null;
        state.pendingStreamPayload = null;
        if (state.streamTimer) {
            clearInterval(state.streamTimer);
            state.streamTimer = null;
        }
        if (state.streamView) {
            var pw = state.streamView.paintWidgets || [];
            for (var i = 0; i < pw.length; i++) pw[i].destroy();
            var tpw = state.streamView.toolPaintWidgets || [];
            for (var j = 0; j < tpw.length; j++) tpw[j].destroy();
        }
        state.streamView = null;
        streamingRoot.innerHTML = '';
        scrollManager.setStreaming(false);
        updateDisclaimer();
    }

    function updateStreaming(payload) {
        if (!payload) {
            clearStreaming();
            return;
        }
        // If finalized message with same id is already mounted, suppress duplicate streaming entry
        if (state.mounted.has(payload.messageId)) {
            clearStreaming();
            return;
        }
        state.pendingStreamPayload = payload;
        if (!state.streamRaf) {
            state.streamRaf = true;
            requestAnimationFrame(function () {
                state.streamRaf = false;
                if (state.pendingStreamPayload) {
                    commitStreaming(state.pendingStreamPayload);
                    state.pendingStreamPayload = null;
                }
            });
        }
    }

    function commitStreaming(s) {
        state.streaming = s;
        scrollManager.setStreaming(true);
        updateDisclaimer();

        var sv = state.streamView;
        if (!sv || sv.messageId !== s.messageId) {
            clearStreaming();
            state.streaming = s;
            scrollManager.setStreaming(true);
            state.thinkingExpanded['__streaming__'] = !!state.thinkingExpanded[s.messageId];

            var row = document.createElement('div');
            row.className = 'msg-row';
            row.setAttribute('data-msg-id', s.messageId);

            var aWrap = document.createElement('div');
            aWrap.className = 'assistant-row';

            var head = document.createElement('div');
            head.className = 'assistant-header';
            head.innerHTML =
                '<span class="assistant-avatar">' + SVG.sparkle + '</span>' +
                '<span class="assistant-name">Smath</span>' +
                '<span class="assistant-sub active"></span>';
            aWrap.appendChild(head);

            var reasoningHost = document.createElement('div');
            aWrap.appendChild(reasoningHost);

            var toolsHost = document.createElement('div');
            aWrap.appendChild(toolsHost);

            var noticeHost = document.createElement('div');
            aWrap.appendChild(noticeHost);

            var bodyHost = document.createElement('div');
            bodyHost.className = 'md-container';
            bodyHost.style.marginTop = '4px';
            aWrap.appendChild(bodyHost);

            var footer = document.createElement('div');
            footer.className = 'streaming-footer';
            footer.innerHTML = '<span class="spinner"></span><span class="streaming-phase-text"></span>';
            aWrap.appendChild(footer);

            row.appendChild(aWrap);
            streamingRoot.appendChild(row);

            sv = {
                messageId: s.messageId,
                startTimeClient: Date.now() - (s.elapsedMs || 0),
                headPhaseEl: head.querySelector('.assistant-sub'),
                footerPhaseEl: footer.querySelector('.streaming-phase-text'),
                reasoningHost: reasoningHost,
                reasoningBlock: null,
                toolsHost: toolsHost,
                toolsSig: '',
                noticeHost: noticeHost,
                lastNotice: '',
                bodyHost: bodyHost,
                bodyPlainRenderer: null,
                lastSpecialSig: '',
                paintWidgets: [],
                toolPaintWidgets: []
            };
            state.streamView = sv;
            state.streamTimer = setInterval(function () {
                if (sv.reasoningBlock && sv.reasoningBlock._reasoningData) {
                    var el = sv.reasoningBlock._reasoningData.durationEl;
                    if (el) el.textContent = formatDuration(Math.max(0, Date.now() - sv.startTimeClient));
                }
            }, 500);
        }

        var phase = s.phase || '正在生成';
        sv.headPhaseEl.textContent = phase;
        sv.footerPhaseEl.textContent = phase;

        // Reasoning (incremental!)
        if (s.reasoning && s.reasoning.trim()) {
            var elapsed = Math.max(s.elapsedMs || 0, Date.now() - sv.startTimeClient);
            if (!sv.reasoningBlock) {
                sv.reasoningBlock = createReasoningBlock('__streaming__', s.reasoning, elapsed, true, null, sv.paintWidgets);
                sv.reasoningHost.appendChild(sv.reasoningBlock);
            } else {
                var rd = sv.reasoningBlock._reasoningData;
                rd.text = s.reasoning;
                if (rd.durationEl) rd.durationEl.textContent = formatDuration(elapsed);
                if (state.thinkingExpanded['__streaming__']) {
                    if (!rd.renderer) {
                        rd.bodyContent.innerHTML = '';
                        rd.renderer = new global.SmathMarkdown.IncrementalMarkdownView(rd.bodyContent);
                    }
                    rd.renderer.update(s.reasoning, true);
                } else {
                    var lastLine = global.SmathMarkdown.extractLastReasoningLine(s.reasoning);
                    rd.previewEl.textContent = lastLine;
                    rd.previewEl.style.display = lastLine ? 'block' : 'none';
                }
            }
        }

        // Tool events (only rebuild when tool signature changes!)
        if (s.toolTrace && s.toolTrace.length) {
            var tSig = s.toolTrace.map(function (t) {
                return (t.id || t.name) + ':' + (t.running ? '1' : '0') + ':' + (t.ok ? '1' : '0') + ':' + (t.result ? t.result.length : 0);
            }).join('|');
            if (tSig !== sv.toolsSig) {
                sv.toolsSig = tSig;
                for (var tw = 0; tw < sv.toolPaintWidgets.length; tw++) sv.toolPaintWidgets[tw].destroy();
                sv.toolPaintWidgets = [];
                sv.toolsHost.innerHTML = '';
                sv.toolsHost.appendChild(buildToolList(s.toolTrace, s.messageId, sv.toolPaintWidgets));
            }
        } else if (sv.toolsSig) {
            sv.toolsSig = '';
            sv.toolsHost.innerHTML = '';
        }

        // Search notice
        var notice = s.searchNotice || '';
        if (notice !== sv.lastNotice) {
            sv.lastNotice = notice;
            sv.noticeHost.innerHTML = '';
            if (notice) sv.noticeHost.appendChild(createNoticeBanner(notice));
        }

        // Streaming Body: fast path (pure incremental markdown) vs special segments
        var segs = s.segments || [];
        var isSingleMd = segs.length === 1 && segs[0].type === 'markdown';
        if (isSingleMd) {
            if (!sv.bodyPlainRenderer) {
                sv.bodyHost.innerHTML = '';
                sv.bodyPlainRenderer = new global.SmathMarkdown.IncrementalMarkdownView(sv.bodyHost);
            }
            sv.bodyPlainRenderer.update(segs[0].text || '', true);
            sv.lastSpecialSig = '';
        } else if (segs.length > 0) {
            // Multiple segments (contains [$$paint/calc/linalg$$]): keep incremental renderer on trailing markdown if prefix didn't change
            var prefixKey = segs.slice(0, segs.length - 1).map(function (sg) {
                return sg.type + ':' + (sg.closed ? '1' : '0') + ':' + ((sg.text || sg.source || sg.expression || '').length);
            }).join('|');
            var lastSeg = segs[segs.length - 1];
            if (prefixKey === sv.lastSpecialSig && lastSeg.type === 'markdown' && sv.tailMdRenderer) {
                sv.tailMdRenderer.update(lastSeg.text || '', true);
            } else {
                sv.bodyPlainRenderer = null;
                sv.tailMdRenderer = null;
                sv.bodyHost.innerHTML = '';
                for (var idx = 0; idx < segs.length; idx++) {
                    var seg = segs[idx];
                    if (seg.type === 'markdown') {
                        var mv = new global.SmathMarkdown.IncrementalMarkdownView(sv.bodyHost);
                        mv.update(seg.text || '', idx === segs.length - 1);
                        if (idx === segs.length - 1) sv.tailMdRenderer = mv;
                    } else if (seg.type === 'paint') {
                        sv.bodyHost.appendChild(createPaintCard(seg, s.messageId + ':p' + idx, true, sv.paintWidgets));
                    } else if (seg.type === 'calc') {
                        sv.bodyHost.appendChild(createCalcCard(seg));
                    } else if (seg.type === 'linalg') {
                        sv.bodyHost.appendChild(createLinalgCard(seg));
                    }
                }
                sv.lastSpecialSig = prefixKey;
            }
        } else {
            sv.bodyHost.innerHTML = '';
            sv.bodyPlainRenderer = null;
            sv.tailMdRenderer = null;
            sv.lastSpecialSig = '';
        }

        scrollManager.onContentGrowth();
    }

    // ---- Single Delegated Click Handler ----
    column.addEventListener('click', function (e) {
        var link = e.target.closest('a[href]');
        if (link) {
            var href = link.getAttribute('href') || '';
            if (/^https?:\/\//i.test(href)) {
                e.preventDefault();
                bridgeCall('onOpenUrl', href);
                return;
            }
        }

        var target = e.target.closest('[data-action]');
        if (!target) return;
        var action = target.getAttribute('data-action');
        switch (action) {
            case 'copy-raw':
                if (target._copyText) bridgeCall('onCopyText', target._copyText);
                break;
            case 'copy-code': {
                var wrap = target.closest('.code-wrap');
                var code = wrap ? wrap.querySelector('pre code') : null;
                if (code) bridgeCall('onCopyText', code.textContent || '');
                break;
            }
            case 'edit-msg':
                bridgeCall('onEditMessage', target.getAttribute('data-msg-id') || '');
                break;
            case 'retry':
                bridgeCall('onRetry');
                break;
            case 'regenerate':
                bridgeCall('onRegenerate');
                break;
            case 'preview-image':
                bridgeCall('onImageClick', target.getAttribute('data-path') || '');
                break;
            case 'preview-file':
                bridgeCall('onFileClick', target.getAttribute('data-msg-id') || '', target.getAttribute('data-file-id') || '');
                break;
            case 'view-summary':
                bridgeCall('onViewCompressedSummary');
                break;
            case 'open-url':
                bridgeCall('onOpenUrl', target.getAttribute('data-url') || '');
                break;
            case 'paint-reset': {
                var pk = target.getAttribute('data-paint-key');
                var entry = pk && state.paintRegistry[pk];
                if (entry && entry.widget) entry.widget.resetView();
                break;
            }
            case 'paint-edit': {
                var epk = target.getAttribute('data-paint-key');
                var eEntry = epk && state.paintRegistry[epk];
                if (eEntry) bridgeCall('onEditPaint', epk, eEntry.source || '');
                break;
            }
            case 'toggle-reasoning': {
                var owner = target.getAttribute('data-owner');
                var block = target.closest('.reasoning-block');
                if (!block || !block._reasoningData) break;
                var rd = block._reasoningData;
                var nextExp = !state.thinkingExpanded[owner];
                state.thinkingExpanded[owner] = nextExp;
                block.classList.toggle('expanded', nextExp);
                rd.bodyWrap.style.display = nextExp ? 'block' : 'none';
                var lastLine = global.SmathMarkdown.extractLastReasoningLine(rd.text);
                rd.previewEl.textContent = lastLine;
                rd.previewEl.style.display = (!nextExp && lastLine) ? 'block' : 'none';
                rd.toggleBtn.innerHTML = '<span>' + (nextExp ? '收起' : '展开') + '</span>' + (nextExp ? SVG.expandLess : SVG.expandMore);
                if (nextExp && !rd.rendered) {
                    rd.rendered = true;
                    if (rd.segments && rd.segments.length > 0 && !(rd.segments.length === 1 && rd.segments[0].type === 'markdown')) {
                        buildSpecialSegments(rd.bodyContent, rd.segments, rd.active, owner + ':reason', rd.paintWidgetsOut);
                    } else {
                        rd.renderer = new global.SmathMarkdown.IncrementalMarkdownView(rd.bodyContent);
                        rd.renderer.update(rd.text, rd.active);
                    }
                }
                break;
            }
            case 'toggle-tool': {
                var tKey = target.getAttribute('data-tool-key');
                var card = target.closest('.tool-card');
                if (!card || !card._toolData) break;
                var nextOpen = !state.toolExpanded[tKey];
                state.toolExpanded[tKey] = nextOpen;
                card._toolBody.style.display = nextOpen ? 'flex' : 'none';
                card._toolBtn.innerHTML = nextOpen ? SVG.expandLess : SVG.expandMore;
                if (nextOpen && !card._toolBody.childNodes.length) {
                    populateToolBody(card._toolBody, card._toolData, card._paintWidgetsOut);
                }
                var detailEl = card.querySelector('.tool-detail');
                if (nextOpen && detailEl) {
                    detailEl.style.display = 'none';
                } else if (!nextOpen) {
                    if (detailEl) {
                        detailEl.style.display = 'block';
                    } else if (card._toolData.detail) {
                        var d = document.createElement('div');
                        d.className = 'tool-detail';
                        d.textContent = card._toolData.detail;
                        card._toolMain.appendChild(d);
                    }
                }
                break;
            }
            case 'toggle-raw-error': {
                var mId = target.getAttribute('data-msg-id');
                var eCard = target.closest('.error-card');
                var pre = eCard ? eCard.querySelector('.error-raw') : null;
                if (pre) {
                    var nextShow = !state.rawErrorExpanded[mId];
                    state.rawErrorExpanded[mId] = nextShow;
                    pre.style.display = nextShow ? 'block' : 'none';
                    target.textContent = nextShow ? '收起原始错误' : '原始错误';
                }
                break;
            }
        }
    });

    // ---- Public Kotlin -> JS API ----
    global.SmathChat = {
        setConfig: function (cfg) {
            if (!cfg) return;
            var prevDark = document.documentElement.classList.contains('dark');
            document.documentElement.classList.toggle('dark', !!cfg.dark);
            if (typeof cfg.fontScale === 'number' && cfg.fontScale > 0) {
                document.documentElement.style.setProperty('--font-scale', String(cfg.fontScale));
            }
            document.body.classList.toggle('hide-citations', cfg.showSearchCitations === false);
            scrollManager.setConfig(cfg.autoFollowStreaming !== false);
            if (prevDark !== !!cfg.dark) {
                global.SmathPaint.redrawAll();
            }
        },

        syncMessages: function (payload) {
            syncMessages(payload || {});
        },

        updateStreaming: function (payload) {
            updateStreaming(payload || null);
        },

        requestStick: function () {
            scrollManager.requestStick();
        },

        pinToBottom: function (smooth) {
            scrollManager.pinToBottom(!!smooth);
        },

        jumpToMessage: function (index) {
            if (typeof index !== 'number' || index < 0) return;
            if (index >= state.messages.length) {
                // Jump to streaming item
                var sEl = streamingRoot.firstElementChild;
                if (sEl) scrollManager.jumpToElement(sEl);
                else scrollManager.pinToBottom(true);
                return;
            }
            if (index < state.windowStart) {
                prependEarlierBatch(Math.max(0, index - 4));
            }
            var targetMsg = state.messages[index];
            var rec = targetMsg && state.mounted.get(targetMsg.id);
            if (rec && rec.el) {
                scrollManager.jumpToElement(rec.el);
            }
        },

        updatePaintBlock: function (paintKey, source, paintDoc) {
            var entry = state.paintRegistry[paintKey];
            if (!entry) return;
            if (entry.widget) {
                entry.widget.destroy();
                entry.widget = null;
            }
            entry.source = source || '';
            if (entry.mount) {
                entry.mount(paintDoc, source);
            }
        }
    };

    bridgeCall('onReady');
})(window);
