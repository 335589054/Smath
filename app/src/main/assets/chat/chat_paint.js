/**
 * High-DPI HTML5 <canvas> infinite plotting engine for Smath PaintDocument commands.
 * Expressions are compiled ONCE into reusable AST evaluators (zero per-point string parsing).
 */
(function (global) {
    'use strict';

    function cAdd(a, b) { return [a[0] + b[0], a[1] + b[1]]; }
    function cSub(a, b) { return [a[0] - b[0], a[1] - b[1]]; }
    function cMul(a, b) { return [a[0] * b[0] - a[1] * b[1], a[0] * b[1] + a[1] * b[0]]; }
    function cDiv(a, b) {
        var d = b[0] * b[0] + b[1] * b[1];
        if (d === 0) return [NaN, NaN];
        return [(a[0] * b[0] + a[1] * b[1]) / d, (a[1] * b[0] - a[0] * b[1]) / d];
    }
    function cExp(z) {
        var er = Math.exp(z[0]);
        return [er * Math.cos(z[1]), er * Math.sin(z[1])];
    }
    function cLn(z) {
        if (z[0] === 0 && z[1] === 0) return [NaN, NaN];
        return [Math.log(Math.hypot(z[0], z[1])), Math.atan2(z[1], z[0])];
    }
    function cPow(a, b) {
        if (b[1] === 0 && b[0] === 0) return [1, 0];
        if (a[1] === 0 && a[0] === 0 && b[1] === 0 && b[0] > 0) return [0, 0];
        if (a[1] === 0 && a[0] > 0 && b[1] === 0) return [Math.pow(a[0], b[0]), 0];
        return cExp(cMul(cLn(a), b));
    }
    function cSqrt(z) {
        if (z[1] === 0 && z[0] >= 0) return [Math.sqrt(z[0]), 0];
        var r = Math.sqrt(Math.hypot(z[0], z[1]));
        var th = Math.atan2(z[1], z[0]) / 2;
        return [r * Math.cos(th), r * Math.sin(th)];
    }

    var exprCache = Object.create(null);

    function compileExpr(source) {
        if (exprCache[source]) return exprCache[source];
        var pos = 0;
        var len = source.length;
        function skip() { while (pos < len && /\s/.test(source.charAt(pos))) pos++; }
        function match(ch) { skip(); if (pos < len && source.charAt(pos) === ch) { pos++; return true; } return false; }

        function parseAdd() {
            var left = parseMul();
            while (true) {
                skip();
                if (match('+')) { var r1 = parseMul(); left = (function (a, b) { return function (x) { return cAdd(a(x), b(x)); }; })(left, r1); }
                else if (match('-')) { var r2 = parseMul(); left = (function (a, b) { return function (x) { return cSub(a(x), b(x)); }; })(left, r2); }
                else return left;
            }
        }
        function parseMul() {
            var left = parseUnary();
            while (true) {
                skip();
                if (match('*')) { var r1 = parseUnary(); left = (function (a, b) { return function (x) { return cMul(a(x), b(x)); }; })(left, r1); }
                else if (match('/')) { var r2 = parseUnary(); left = (function (a, b) { return function (x) { return cDiv(a(x), b(x)); }; })(left, r2); }
                else if (pos < len && /[A-Za-z0-9_(]/.test(source.charAt(pos))) {
                    var r3 = parseUnary();
                    left = (function (a, b) { return function (x) { return cMul(a(x), b(x)); }; })(left, r3);
                } else return left;
            }
        }
        function parseUnary() {
            skip();
            if (match('+')) return parseUnary();
            if (match('-')) {
                var inner = parseUnary();
                return function (x) { var v = inner(x); return [-v[0], -v[1]]; };
            }
            return parsePow();
        }
        function parsePow() {
            var base = parsePrimary();
            skip();
            if (match('^')) {
                var exp = parseUnary();
                return function (x) { return cPow(base(x), exp(x)); };
            }
            return base;
        }
        function parsePrimary() {
            skip();
            if (match('(')) {
                var inner = parseAdd();
                match(')');
                return inner;
            }
            var ch = source.charAt(pos);
            if ((ch >= '0' && ch <= '9') || (ch === '.' && pos + 1 < len && source.charAt(pos + 1) >= '0' && source.charAt(pos + 1) <= '9')) {
                var start = pos;
                while (pos < len && source.charAt(pos) >= '0' && source.charAt(pos) <= '9') pos++;
                if (pos < len && source.charAt(pos) === '.') {
                    pos++;
                    while (pos < len && source.charAt(pos) >= '0' && source.charAt(pos) <= '9') pos++;
                }
                if (pos < len && (source.charAt(pos) === 'e' || source.charAt(pos) === 'E')) {
                    var es = pos++;
                    if (pos < len && (source.charAt(pos) === '+' || source.charAt(pos) === '-')) pos++;
                    var ds = pos;
                    while (pos < len && source.charAt(pos) >= '0' && source.charAt(pos) <= '9') pos++;
                    if (ds === pos) pos = es;
                }
                var val = Number(source.slice(start, pos));
                return function () { return [val, 0]; };
            }
            if (/[A-Za-z_]/.test(ch)) {
                var idStart = pos;
                while (pos < len && /[A-Za-z0-9_]/.test(source.charAt(pos))) pos++;
                var name = source.slice(idStart, pos).toLowerCase();
                skip();
                if (match('(')) {
                    var args = [];
                    if (!match(')')) {
                        while (true) {
                            args.push(parseAdd());
                            if (!match(',')) break;
                        }
                        match(')');
                    }
                    return makeFn(name, args);
                }
                if (name === 'pi') return function () { return [Math.PI, 0]; };
                if (name === 'e') return function () { return [Math.E, 0]; };
                if (name === 'i' || name === 'j') return function () { return [0, 1]; };
                if (name === 'x' || name === 't') return function (x) { return [x, 0]; };
            }
            return function () { return [NaN, NaN]; };
        }
        function makeFn(name, args) {
            if (name === 'log' && args.length === 2) {
                var b = args[0], v = args[1];
                return function (x) { return cDiv(cLn(v(x)), cLn(b(x))); };
            }
            var a0 = args[0] || function () { return [NaN, NaN]; };
            var realFn = function (fn) {
                return function (x) {
                    var z = a0(x);
                    if (Math.abs(z[1]) >= 1e-10) return [NaN, NaN];
                    return [fn(z[0]), 0];
                };
            };
            switch (name) {
                case 'sin': return realFn(Math.sin);
                case 'cos': return realFn(Math.cos);
                case 'tan': return realFn(Math.tan);
                case 'asin': return realFn(Math.asin);
                case 'acos': return realFn(Math.acos);
                case 'atan': return realFn(Math.atan);
                case 'sinh': return realFn(Math.sinh);
                case 'cosh': return realFn(Math.cosh);
                case 'tanh': return realFn(Math.tanh);
                case 'floor': return realFn(Math.floor);
                case 'ceil': return realFn(Math.ceil);
                case 'round': return realFn(Math.round);
                case 'sqrt': return function (x) { return cSqrt(a0(x)); };
                case 'abs': return function (x) { var z = a0(x); return [Math.hypot(z[0], z[1]), 0]; };
                case 'exp': return function (x) { return cExp(a0(x)); };
                case 'ln': return function (x) { return cLn(a0(x)); };
                case 'log10': return function (x) { return cDiv(cLn(a0(x)), [Math.LN10, 0]); };
                case 're': return function (x) { return [a0(x)[0], 0]; };
                case 'im': return function (x) { return [a0(x)[1], 0]; };
                case 'conj': return function (x) { var z = a0(x); return [z[0], -z[1]]; };
                case 'arg': return function (x) { var z = a0(x); return [Math.atan2(z[1], z[0]), 0]; };
                default: return function () { return [NaN, NaN]; };
            }
        }
        var fn;
        try {
            fn = parseAdd();
        } catch (e) {
            fn = function () { return [NaN, NaN]; };
        }
        exprCache[source] = fn;
        return fn;
    }

    function drawGrid(ctx, scale, step, drawScale, pan, w, h, gridColor, axisColor) {
        var unit = scale * step * drawScale;
        if (!isFinite(unit) || unit <= 0 || w <= 0 || h <= 0) return;
        var stride = Math.max(1, Math.ceil(Math.max(w, h) / unit / 400));
        var stepPx = unit * stride;
        if (!isFinite(stepPx) || stepPx <= 0) return;
        var originX = w / 2 + pan.x;
        var originY = h / 2 + pan.y;

        ctx.strokeStyle = gridColor;
        ctx.lineWidth = 1;
        ctx.beginPath();
        var x = originX - Math.floor(originX / stepPx) * stepPx;
        if (x < 0) x += stepPx;
        for (var gx = 0; x <= w && gx < 500; gx++, x += stepPx) {
            ctx.moveTo(x, 0);
            ctx.lineTo(x, h);
        }
        var y = originY - Math.floor(originY / stepPx) * stepPx;
        if (y < 0) y += stepPx;
        for (var gy = 0; y <= h && gy < 500; gy++, y += stepPx) {
            ctx.moveTo(0, y);
            ctx.lineTo(w, y);
        }
        ctx.stroke();

        ctx.strokeStyle = axisColor;
        ctx.lineWidth = 1.6;
        ctx.beginPath();
        if (originX >= 0 && originX <= w) {
            ctx.moveTo(originX, 0);
            ctx.lineTo(originX, h);
        }
        if (originY >= 0 && originY <= h) {
            ctx.moveTo(0, originY);
            ctx.lineTo(w, originY);
        }
        ctx.stroke();
    }

    var activeWidgets = [];

    function PaintCanvasWidget(canvasEl, doc) {
        var self = this;
        this.canvas = canvasEl;
        this.doc = doc;
        this.zoom = 1;
        this.pan = { x: 0, y: 0 };
        this.compiled = [];
        this.rafPending = false;
        this.compileCommands();

        // Pointer / touch pan + pinch zoom
        var pointers = new Map();
        var lastDist = 0;
        var lastCenter = null;

        canvasEl.addEventListener('pointerdown', function (e) {
            canvasEl.setPointerCapture(e.pointerId);
            pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
            if (pointers.size === 2) {
                var pts = Array.from(pointers.values());
                lastDist = Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y);
                lastCenter = { x: (pts[0].x + pts[1].x) / 2, y: (pts[0].y + pts[1].y) / 2 };
            }
            e.stopPropagation();
        });

        canvasEl.addEventListener('pointermove', function (e) {
            if (!pointers.has(e.pointerId)) return;
            var prev = pointers.get(e.pointerId);
            var cur = { x: e.clientX, y: e.clientY };
            pointers.set(e.pointerId, cur);
            if (pointers.size === 1) {
                self.pan.x = Math.max(-100000, Math.min(100000, self.pan.x + (cur.x - prev.x)));
                self.pan.y = Math.max(-100000, Math.min(100000, self.pan.y + (cur.y - prev.y)));
                self.scheduleDraw();
            } else if (pointers.size === 2) {
                var pts = Array.from(pointers.values());
                var dist = Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y);
                var center = { x: (pts[0].x + pts[1].x) / 2, y: (pts[0].y + pts[1].y) / 2 };
                if (lastDist > 4 && dist > 4) {
                    var ratio = dist / lastDist;
                    self.zoom = Math.max(0.25, Math.min(8, self.zoom * ratio));
                }
                if (lastCenter) {
                    self.pan.x = Math.max(-100000, Math.min(100000, self.pan.x + (center.x - lastCenter.x)));
                    self.pan.y = Math.max(-100000, Math.min(100000, self.pan.y + (center.y - lastCenter.y)));
                }
                lastDist = dist;
                lastCenter = center;
                self.scheduleDraw();
            }
            e.stopPropagation();
        });

        function up(e) {
            pointers.delete(e.pointerId);
            if (pointers.size < 2) {
                lastDist = 0;
                lastCenter = null;
            }
        }
        canvasEl.addEventListener('pointerup', up);
        canvasEl.addEventListener('pointercancel', up);

        if (typeof ResizeObserver !== 'undefined') {
            this.ro = new ResizeObserver(function () { self.scheduleDraw(); });
            this.ro.observe(canvasEl);
        }
        activeWidgets.push(this);
        this.scheduleDraw();
    }

    PaintCanvasWidget.prototype.compileCommands = function () {
        var cmds = (this.doc && this.doc.commands) || [];
        this.compiled = cmds.map(function (c) {
            if (c.type === 'function') {
                return { cmd: c, fn: compileExpr(c.expression || '') };
            }
            if (c.type === 'param') {
                return { cmd: c, fx: compileExpr(c.xExpression || ''), fy: compileExpr(c.yExpression || '') };
            }
            return { cmd: c };
        });
    };

    PaintCanvasWidget.prototype.setDocument = function (doc) {
        this.doc = doc;
        this.zoom = 1;
        this.pan = { x: 0, y: 0 };
        this.compileCommands();
        this.scheduleDraw();
    };

    PaintCanvasWidget.prototype.resetView = function () {
        this.zoom = 1;
        this.pan = { x: 0, y: 0 };
        this.scheduleDraw();
    };

    PaintCanvasWidget.prototype.scheduleDraw = function () {
        if (this.rafPending) return;
        this.rafPending = true;
        var self = this;
        requestAnimationFrame(function () {
            self.rafPending = false;
            self.draw();
        });
    };

    PaintCanvasWidget.prototype.draw = function () {
        var canvas = this.canvas;
        var doc = this.doc;
        if (!canvas || !doc) return;
        var cssW = canvas.clientWidth;
        if (cssW <= 0) return;
        var docW = Math.max(1, doc.width || 720);
        var docH = Math.max(1, doc.height || 720);
        var cssH = Math.max(120, Math.round(cssW * docH / docW));
        var dpr = Math.min(window.devicePixelRatio || 1, 3);
        var targetW = Math.round(cssW * dpr);
        var targetH = Math.round(cssH * dpr);
        if (canvas.width !== targetW || canvas.height !== targetH) {
            canvas.width = targetW;
            canvas.height = targetH;
            canvas.style.height = cssH + 'px';
        }
        var ctx = canvas.getContext('2d');
        if (!ctx) return;

        var dark = document.documentElement.classList.contains('dark');
        ctx.save();
        ctx.scale(dpr, dpr);
        ctx.fillStyle = dark ? '#0b111b' : '#ffffff';
        ctx.fillRect(0, 0, cssW, cssH);

        var halfW = cssW / 2;
        var halfH = cssH / 2;
        var fit = Math.max(0.0001, Math.min(cssW / docW, cssH / docH));
        var drawScale = Math.max(0.0001, this.zoom * fit);
        var docLeft = (-halfW - this.pan.x) / drawScale;
        var docRight = (halfW - this.pan.x) / drawScale;
        var gridColor = dark ? 'rgba(255,255,255,0.10)' : 'rgba(0,0,0,0.10)';
        var axisColor = dark ? 'rgba(255,255,255,0.55)' : 'rgba(0,0,0,0.55)';

        for (var a = 0; a < this.compiled.length; a++) {
            var ac = this.compiled[a].cmd;
            if (ac.type === 'axes') {
                drawGrid(ctx, ac.scale, ac.gridStep, drawScale, this.pan, cssW, cssH, gridColor, axisColor);
            }
        }

        ctx.translate(halfW + this.pan.x, halfH + this.pan.y);
        ctx.scale(drawScale, drawScale);

        var currentColor = dark ? '#ffffff' : '#000000';
        var currentStroke = 2;

        for (var i = 0; i < this.compiled.length; i++) {
            var entry = this.compiled[i];
            var cmd = entry.cmd;
            switch (cmd.type) {
                case 'color':
                    currentColor = 'rgb(' + cmd.r + ',' + cmd.g + ',' + cmd.b + ')';
                    break;
                case 'stroke':
                    currentStroke = cmd.width;
                    break;
                case 'text':
                    ctx.fillStyle = currentColor;
                    ctx.font = (10 * cmd.scale) + 'px -apple-system, sans-serif';
                    ctx.textBaseline = 'alphabetic';
                    ctx.fillText(cmd.text || '', cmd.x, -cmd.y);
                    break;
                case 'function': {
                    var step = Math.max(0.02, 2 / drawScale);
                    ctx.strokeStyle = currentColor;
                    ctx.lineWidth = currentStroke / drawScale;
                    ctx.beginPath();
                    var started = false;
                    var px = docLeft;
                    for (var g = 0; px <= docRight && g < 6000; g++, px += step) {
                        var y = entry.fn(px / cmd.scale);
                        if (!isFinite(y[0]) || Math.abs(y[1]) >= 1e-10) {
                            started = false;
                        } else {
                            var sy = -y[0] * cmd.scale;
                            if (!isFinite(sy)) {
                                started = false;
                            } else if (!started) {
                                ctx.moveTo(px, sy);
                                started = true;
                            } else {
                                ctx.lineTo(px, sy);
                            }
                        }
                    }
                    ctx.stroke();
                    break;
                }
                case 'param': {
                    var samples = Math.max(40, Math.min(3000, cmd.samples || 600));
                    ctx.strokeStyle = currentColor;
                    ctx.lineWidth = currentStroke / drawScale;
                    ctx.beginPath();
                    var pStarted = false;
                    for (var s = 0; s <= samples; s++) {
                        var t = cmd.tStart + (cmd.tEnd - cmd.tStart) * (s / samples);
                        var xv = entry.fx(t);
                        var yv = entry.fy(t);
                        if (!isFinite(xv[0]) || !isFinite(yv[0]) || Math.abs(xv[1]) >= 1e-10 || Math.abs(yv[1]) >= 1e-10) {
                            pStarted = false;
                            continue;
                        }
                        var sx = xv[0] * cmd.scale;
                        var sy2 = -yv[0] * cmd.scale;
                        if (!isFinite(sx) || !isFinite(sy2)) {
                            pStarted = false;
                            continue;
                        }
                        if (!pStarted) {
                            ctx.moveTo(sx, sy2);
                            pStarted = true;
                        } else {
                            ctx.lineTo(sx, sy2);
                        }
                    }
                    ctx.stroke();
                    break;
                }
                case 'line':
                    ctx.strokeStyle = currentColor;
                    ctx.lineWidth = currentStroke / drawScale;
                    ctx.beginPath();
                    ctx.moveTo(cmd.x1, -cmd.y1);
                    ctx.lineTo(cmd.x2, -cmd.y2);
                    ctx.stroke();
                    break;
                case 'point':
                    ctx.fillStyle = currentColor;
                    ctx.beginPath();
                    ctx.arc(cmd.x, -cmd.y, (currentStroke * 1.8) / drawScale, 0, Math.PI * 2);
                    ctx.fill();
                    break;
            }
        }
        ctx.restore();
    };

    PaintCanvasWidget.prototype.destroy = function () {
        if (this.ro) this.ro.disconnect();
        var idx = activeWidgets.indexOf(this);
        if (idx >= 0) activeWidgets.splice(idx, 1);
    };

    function redrawAll() {
        for (var i = 0; i < activeWidgets.length; i++) {
            activeWidgets[i].scheduleDraw();
        }
    }

    global.SmathPaint = {
        PaintCanvasWidget: PaintCanvasWidget,
        redrawAll: redrawAll
    };
})(window);
