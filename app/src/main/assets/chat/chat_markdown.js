/**
 * Incremental Markdown + KaTeX renderer.
 * Frozen-prefix / UNSTABLE_TAIL_BLOCKS = 2 streaming strategy adapted from
 * @deepseek-ai/dsh-client-ui-primitives (src/client/markdown/incremental.ts, MIT License).
 */
(function (global) {
    'use strict';

    var UNSTABLE_TAIL_BLOCKS = 2;

    var KATEX_OPTIONS = {
        delimiters: [
            { left: '$$', right: '$$', display: true },
            { left: '\\[', right: '\\]', display: true },
            { left: '$', right: '$', display: false },
            { left: '\\(', right: '\\)', display: false }
        ],
        throwOnError: false,
        strict: false,
        trust: false,
        macros: {
            '\\R': '\\mathbb{R}',
            '\\N': '\\mathbb{N}',
            '\\Z': '\\mathbb{Z}',
            '\\Q': '\\mathbb{Q}',
            '\\C': '\\mathbb{C}'
        }
    };

    if (global.DOMPurify) {
        global.DOMPurify.addHook('afterSanitizeAttributes', function (node) {
            if (node.tagName === 'A') {
                node.setAttribute('rel', 'noopener noreferrer');
            }
        });
    }

    if (global.marked) {
        global.marked.setOptions({ gfm: true, breaks: true });
    }

    function escapeHtml(text) {
        return String(text)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;');
    }

    function rewriteTags(body) {
        if (body.indexOf('\\tag') === -1) return body;
        return body.replace(/\\tag(\*?)\s*\{([^{}]*)\}/g, function (_, star, inner) {
            var label = inner.trim();
            if (!label) return '';
            var text = star ? label : '(' + label + ')';
            return '\\qquad\\text{' + text + '}';
        });
    }

    function protectMath(text) {
        var store = [];
        var pattern = /```[\s\S]*?```|`[^`\n]*`|\$\$[\s\S]*?\$\$|\\\[[\s\S]*?\\\]|\$[^$\n]+?\$|\\\([\s\S]*?\\\)/g;
        var protectedText = text.replace(pattern, function (match) {
            if (match.charAt(0) === '`') return match;
            var first = match.slice(0, 2);
            var body;
            var display;
            if (first === '$$' || first === '\\[') {
                body = match.slice(2, -2);
                display = true;
            } else if (first === '\\(') {
                body = match.slice(2, -2);
                display = false;
            } else {
                body = match.slice(1, -1);
                display = false;
            }
            body = body.replace(/^[ \t]*>[ \t]?/gm, '');
            body = rewriteTags(body);
            if (!body.trim()) return match;
            var token = 'SMATHPLACE' + store.length + 'X';
            store.push({ body: body, display: display });
            return token;
        });
        return { text: protectedText, store: store };
    }

    function restoreMath(html, store) {
        if (!store.length) return html;
        return html.replace(/SMATHPLACE(\d+)X/g, function (_, index) {
            var item = store[Number(index)];
            if (!item) return '';
            var body = escapeHtml(item.body);
            return item.display ? '\\[' + body + '\\]' : '\\(' + body + '\\)';
        });
    }

    function enhanceCodeBlocks(root) {
        var pres = root.querySelectorAll('pre');
        for (var i = 0; i < pres.length; i++) {
            var pre = pres[i];
            if (pre.parentNode && pre.parentNode.classList && pre.parentNode.classList.contains('code-wrap')) {
                continue;
            }
            var wrap = document.createElement('div');
            wrap.className = 'code-wrap';
            pre.parentNode.insertBefore(wrap, pre);
            wrap.appendChild(pre);
            var btn = document.createElement('button');
            btn.type = 'button';
            btn.className = 'code-copy-btn';
            btn.setAttribute('data-action', 'copy-code');
            btn.textContent = '复制';
            wrap.appendChild(btn);
        }
    }

    /**
     * Batched read/write display-math setup: eliminates forced synchronous layout thrashing.
     */
    function setupDisplayMath(root) {
        var blocks = root.querySelectorAll('.katex-display');
        if (!blocks.length) return;
        var formulas = new Array(blocks.length);
        // Pass 1: write style resets
        for (var i = 0; i < blocks.length; i++) {
            var f = blocks[i].querySelector('.katex');
            formulas[i] = f;
            if (f) {
                f.style.transform = 'none';
                f.style.maxWidth = 'none';
                f.style.display = 'inline-block';
            }
        }
        // Pass 2: batch all layout reads
        var scrollables = new Array(blocks.length);
        for (var j = 0; j < blocks.length; j++) {
            var formula = formulas[j];
            var fw = formula ? (formula.scrollWidth || formula.getBoundingClientRect().width) : 0;
            scrollables[j] = fw > blocks[j].clientWidth + 1;
        }
        // Pass 3: batch all DOM mutations
        for (var k = 0; k < blocks.length; k++) {
            var block = blocks[k];
            var sc = scrollables[k];
            block.classList.toggle('is-scrollable', sc);
            block.setAttribute('tabindex', '0');
            block.setAttribute('role', 'group');
            block.setAttribute('aria-label', sc ? '公式，可左右滑动查看' : '公式');
            block.scrollLeft = 0;
        }
    }

    function renderMarkdownInto(el, markdown) {
        var text = markdown || '';
        if (!text.trim()) {
            el.innerHTML = '';
            return;
        }
        var prepared = protectMath(text);
        var html;
        try {
            if (global.marked) {
                html = global.marked.parse(prepared.text);
            } else {
                html = '<p>' + escapeHtml(prepared.text).replace(/\n/g, '<br>') + '</p>';
            }
        } catch (e) {
            html = '<p>' + escapeHtml(prepared.text).replace(/\n/g, '<br>') + '</p>';
        }
        if (global.DOMPurify) {
            html = global.DOMPurify.sanitize(html, {
                USE_PROFILES: { html: true },
                ADD_ATTR: ['target', 'rel', 'class']
            });
        }
        el.innerHTML = restoreMath(html, prepared.store) || '';
        enhanceCodeBlocks(el);
        if (global.renderMathInElement) {
            try {
                global.renderMathInElement(el, KATEX_OPTIONS);
            } catch (e) {
                // Keep raw formula text if KaTeX fails.
            }
        }
        setupDisplayMath(el);
    }

    /**
     * Check whether a markdown prefix has balanced fenced code blocks and display math blocks,
     * so incremental freezing never slices inside an open fence or $$ / \[ block.
     */
    function isBalancedPrefix(text) {
        var inFence = false;
        var fenceChar = '';
        var fenceLen = 0;
        var inDollarDisplay = false;
        var bracketDepth = 0;
        var lines = text.split('\n');
        for (var i = 0; i < lines.length; i++) {
            var line = lines[i];
            var fenceMatch = /^ {0,3}(`{3,}|~{3,})/.exec(line);
            if (fenceMatch) {
                var run = fenceMatch[1];
                if (!inFence) {
                    inFence = true;
                    fenceChar = run.charAt(0);
                    fenceLen = run.length;
                } else if (run.charAt(0) === fenceChar && run.length >= fenceLen && /^[ \t]*$/.test(line.slice(fenceMatch[0].length))) {
                    inFence = false;
                }
                continue;
            }
            if (inFence) continue;
            // Scan $$ and \[ / \] outside inline backticks
            var inInlineCode = false;
            for (var c = 0; c < line.length; c++) {
                var ch = line.charAt(c);
                if (ch === '`') {
                    inInlineCode = !inInlineCode;
                    continue;
                }
                if (inInlineCode) continue;
                if (ch === '\\' && c + 1 < line.length) {
                    var next = line.charAt(c + 1);
                    if (next === '[') { bracketDepth++; c++; continue; }
                    if (next === ']') { if (bracketDepth > 0) bracketDepth--; c++; continue; }
                    c++;
                    continue;
                }
                if (ch === '$' && line.charAt(c + 1) === '$') {
                    inDollarDisplay = !inDollarDisplay;
                    c++;
                }
            }
        }
        return !inFence && !inDollarDisplay && bracketDepth === 0;
    }

    /**
     * Incremental block-level renderer for one Markdown segment.
     * During append-only streaming, completed top-level blocks are frozen as immutable DOM nodes
     * and only the final <= 2 blocks are re-parsed & KaTeX-typeset.
     */
    function IncrementalMarkdownView(parentEl) {
        this.root = document.createElement('div');
        this.root.className = 'md-prose';
        this.frozenRoot = document.createElement('div');
        this.frozenRoot.className = 'md-frozen';
        this.tailRoot = document.createElement('div');
        this.tailRoot.className = 'md-tail';
        this.root.appendChild(this.frozenRoot);
        this.root.appendChild(this.tailRoot);
        if (parentEl) parentEl.appendChild(this.root);

        this.prevText = '';
        this.tailStart = 0;
        this.finalized = false;
    }

    IncrementalMarkdownView.prototype.reset = function () {
        this.frozenRoot.innerHTML = '';
        this.tailRoot.innerHTML = '';
        this.prevText = '';
        this.tailStart = 0;
        this.finalized = false;
    };

    IncrementalMarkdownView.prototype.update = function (text, streaming) {
        var nextText = text || '';
        if (nextText === this.prevText && (!streaming === this.finalized)) {
            return;
        }
        if (!streaming) {
            if (this.tailStart > 0 && nextText.startsWith(this.prevText)) {
                // Flush only the remaining tail when transitioning streaming -> finalized!
                var rest = nextText.slice(this.tailStart);
                if (rest.trim()) {
                    var blockEl = document.createElement('div');
                    blockEl.className = 'md-block';
                    renderMarkdownInto(blockEl, rest);
                    this.frozenRoot.appendChild(blockEl);
                }
                this.tailRoot.innerHTML = '';
                this.tailStart = nextText.length;
                this.prevText = nextText;
                this.finalized = true;
                return;
            }
            this.reset();
            if (nextText.trim()) {
                var fullEl = document.createElement('div');
                fullEl.className = 'md-block';
                renderMarkdownInto(fullEl, nextText);
                this.frozenRoot.appendChild(fullEl);
            }
            this.prevText = nextText;
            this.tailStart = nextText.length;
            this.finalized = true;
            return;
        }

        // Streaming mode: if non-append mutation occurred, reset prefix.
        if (this.finalized || !nextText.startsWith(this.prevText)) {
            this.reset();
        }
        this.prevText = nextText;

        var slice = nextText.slice(this.tailStart);
        if (!slice.trim()) {
            this.tailRoot.innerHTML = '';
            return;
        }

        if (global.marked && global.marked.lexer) {
            try {
                var tokens = global.marked.lexer(slice);
                var freezeLimit = tokens.length - UNSTABLE_TAIL_BLOCKS;
                if (freezeLimit > 0) {
                    var consumed = 0;
                    var bestCut = 0;
                    var bestIdx = 0;
                    for (var i = 0; i < freezeLimit; i++) {
                        consumed += tokens[i].raw.length;
                        if (isBalancedPrefix(slice.slice(0, consumed))) {
                            bestCut = consumed;
                            bestIdx = i + 1;
                        }
                    }
                    if (bestCut > 0 && bestIdx > 0) {
                        var frozenChunk = slice.slice(0, bestCut);
                        if (frozenChunk.trim()) {
                            var frozenNode = document.createElement('div');
                            frozenNode.className = 'md-block';
                            renderMarkdownInto(frozenNode, frozenChunk);
                            this.frozenRoot.appendChild(frozenNode);
                        }
                        this.tailStart += bestCut;
                        slice = nextText.slice(this.tailStart);
                    }
                }
            } catch (e) {
                // Fallback to rendering current slice in tailRoot.
            }
        }
        renderMarkdownInto(this.tailRoot, slice);
    };

    /**
     * Fast O(lastLineLength) reverse scan to extract the last non-blank line for collapsed reasoning preview.
     */
    function extractLastReasoningLine(text) {
        if (!text) return '';
        var end = text.length;
        while (end > 0) {
            var nl = text.lastIndexOf('\n', end - 1);
            var raw = text.slice(nl + 1, end).trim();
            var cleaned = raw.replace(/^[>#*\-\s]+/, '').trim();
            if (cleaned) return cleaned;
            if (nl < 0) break;
            end = nl;
        }
        return '';
    }

    global.SmathMarkdown = {
        IncrementalMarkdownView: IncrementalMarkdownView,
        renderMarkdownInto: renderMarkdownInto,
        setupDisplayMath: setupDisplayMath,
        extractLastReasoningLine: extractLastReasoningLine,
        escapeHtml: escapeHtml
    };
})(window);
