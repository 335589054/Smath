/**
 * Single-WebView chat scroll & bottom-follow controller.
 * ScrollFollow state machine adapted from @deepseek-ai/dsh-client-ui-chat
 * (use-scroll-follow.ts & use-chat-viewport.ts, MIT License).
 */
(function (global) {
    'use strict';

    function scrollMetrics(el) {
        var height = el.clientHeight;
        return {
            top: el.scrollTop,
            height: height,
            floor: Math.max(0, el.scrollHeight - height)
        };
    }

    function ScrollFollow(initialFollowing, threshold) {
        this.following = !!initialFollowing;
        this.threshold = typeof threshold === 'number' ? threshold : 36;
        this.target = null;
        this.sampledTop = undefined;
    }

    ScrollFollow.prototype.nearBottom = function (metrics) {
        return Math.abs(metrics.floor - metrics.top) <= this.threshold;
    };

    ScrollFollow.prototype.setFollowing = function (active) {
        this.following = !!active;
        if (!this.following) this.target = null;
    };

    ScrollFollow.prototype.sample = function (metrics, movedByReader) {
        if (movedByReader === undefined) {
            movedByReader = this.sampledTop === undefined || Math.abs(metrics.top - this.sampledTop) > 0.5;
        }
        this.sampledTop = metrics.top;
        if (this.target === null && movedByReader) {
            this.following = this.nearBottom(metrics);
        }
        return this.following;
    };

    ScrollFollow.prototype.settle = function (metrics) {
        var target = this.target;
        this.target = null;
        var offTarget = target === null
            ? undefined
            : Math.abs(metrics.top - Math.min(target, metrics.floor)) > this.threshold;
        return this.sample(metrics, offTarget);
    };

    ScrollFollow.prototype.jump = function (el, metrics, top) {
        var animated = this.target !== null;
        this.target = null;
        var clamped = Math.max(0, Math.min(metrics.floor, top));
        if (animated && el.scrollTo) {
            el.scrollTo({ top: clamped, behavior: 'instant' });
        } else if (clamped !== metrics.top) {
            el.scrollTop = clamped;
        }
        var landed = { top: el.scrollTop, height: metrics.height, floor: metrics.floor };
        this.sampledTop = landed.top;
        this.following = this.nearBottom(landed);
        return landed;
    };

    ScrollFollow.prototype.toBottom = function (el, metrics, behavior) {
        this.following = true;
        if (Math.abs(metrics.floor - metrics.top) <= 0.5) {
            return this.jump(el, metrics, metrics.floor);
        }
        if (behavior === 'instant' && this.target !== null) {
            if (this.target !== metrics.floor) {
                this.target = metrics.floor;
                el.scrollTo({ top: metrics.floor, behavior: 'smooth' });
            }
            return metrics;
        }
        if (behavior === 'instant' || (this.target === null && this.nearBottom(metrics))) {
            return this.jump(el, metrics, metrics.floor);
        }
        if (this.target === null) {
            this.target = metrics.floor;
            el.scrollTo({ top: metrics.floor, behavior: 'smooth' });
        }
        return metrics;
    };

    ScrollFollow.prototype.interrupt = function (el, metrics) {
        if (this.target === null) return;
        this.target = null;
        this.sampledTop = metrics.top;
        if (el.scrollTo) {
            el.scrollTo({ top: metrics.top, behavior: 'instant' });
        }
    };

    function ChatScrollManager(scroller, column, callbacks) {
        var self = this;
        this.scroller = scroller;
        this.column = column;
        this.callbacks = callbacks || {};
        this.follow = new ScrollFollow(true, 40);
        this.autoFollowStreaming = true;
        this.isStreaming = false;
        this.userTouching = false;
        this.lastCanScrollForward = null;
        this.suppressScrollSample = false;

        function reportScrollState(metrics) {
            var canForward = (metrics.floor - metrics.top) > 36;
            if (canForward !== self.lastCanScrollForward) {
                self.lastCanScrollForward = canForward;
                if (self.callbacks.onCanScrollForward) {
                    self.callbacks.onCanScrollForward(canForward);
                }
            }
        }

        this.reportNow = function () {
            reportScrollState(scrollMetrics(scroller));
        };

        function onIntent() {
            self.follow.interrupt(scroller, scrollMetrics(scroller));
        }

        scroller.addEventListener('touchstart', function () {
            self.userTouching = true;
            onIntent();
        }, { passive: true, capture: true });

        scroller.addEventListener('pointerdown', function (e) {
            if (e.pointerType !== 'mouse') self.userTouching = true;
            onIntent();
        }, { passive: true, capture: true });

        scroller.addEventListener('wheel', onIntent, { passive: true, capture: true });

        function onTouchEnd() {
            self.userTouching = false;
        }
        document.addEventListener('touchend', onTouchEnd, { passive: true, capture: true });
        document.addEventListener('touchcancel', onTouchEnd, { passive: true, capture: true });
        document.addEventListener('pointerup', onTouchEnd, { passive: true, capture: true });
        document.addEventListener('pointercancel', onTouchEnd, { passive: true, capture: true });

        scroller.addEventListener('scroll', function () {
            if (self.suppressScrollSample) return;
            var m = scrollMetrics(scroller);
            self.follow.sample(m);
            reportScrollState(m);
            if (m.top < 640 && self.callbacks.onNearTop) {
                self.callbacks.onNearTop();
            }
        }, { passive: true });

        if ('onscrollend' in scroller) {
            scroller.addEventListener('scrollend', function () {
                var m = scrollMetrics(scroller);
                self.follow.settle(m);
                reportScrollState(m);
            }, { passive: true });
        }

        if (typeof ResizeObserver !== 'undefined') {
            this.observer = new ResizeObserver(function () {
                var m = scrollMetrics(scroller);
                var allowFollow = self.follow.following && !self.userTouching &&
                    (!self.isStreaming || self.autoFollowStreaming);
                if (allowFollow) {
                    self.follow.toBottom(scroller, m, 'instant');
                    m = scrollMetrics(scroller);
                }
                reportScrollState(m);
            });
            this.observer.observe(column);
            this.observer.observe(scroller);
        }
    }

    ChatScrollManager.prototype.setConfig = function (autoFollowStreaming) {
        this.autoFollowStreaming = !!autoFollowStreaming;
    };

    ChatScrollManager.prototype.setStreaming = function (streaming) {
        this.isStreaming = !!streaming;
    };

    ChatScrollManager.prototype.requestStick = function () {
        this.follow.setFollowing(true);
        this.pinToBottom(false);
    };

    ChatScrollManager.prototype.pinToBottom = function (smooth) {
        var self = this;
        var m = scrollMetrics(this.scroller);
        this.follow.toBottom(this.scroller, m, smooth ? 'smooth' : 'instant');
        this.reportNow();
        if (!smooth) {
            requestAnimationFrame(function () {
                if (self.follow.following && !self.userTouching) {
                    self.follow.toBottom(self.scroller, scrollMetrics(self.scroller), 'instant');
                    self.reportNow();
                }
            });
        }
    };

    ChatScrollManager.prototype.onContentGrowth = function () {
        if (!this.follow.following || this.userTouching) {
            this.reportNow();
            return;
        }
        if (this.isStreaming && !this.autoFollowStreaming) {
            this.reportNow();
            return;
        }
        var m = scrollMetrics(this.scroller);
        this.follow.toBottom(this.scroller, m, 'instant');
        this.reportNow();
    };

    ChatScrollManager.prototype.jumpToElement = function (el) {
        if (!el) return;
        this.follow.setFollowing(false);
        var scrollerRect = this.scroller.getBoundingClientRect();
        var elRect = el.getBoundingClientRect();
        var targetTop = Math.max(0, this.scroller.scrollTop + (elRect.top - scrollerRect.top) - 12);
        var distance = Math.abs(targetTop - this.scroller.scrollTop);
        var behavior = distance > this.scroller.clientHeight * 3 ? 'instant' : 'smooth';
        if (this.scroller.scrollTo) {
            this.scroller.scrollTo({ top: targetTop, behavior: behavior });
        } else {
            this.scroller.scrollTop = targetTop;
        }
        this.reportNow();
    };

    /** Preserve exact viewport position when prepending older history above the current scroll window. */
    ChatScrollManager.prototype.preservePrependAnchor = function (prependFn) {
        var scroller = this.scroller;
        var prevHeight = scroller.scrollHeight;
        var prevTop = scroller.scrollTop;
        this.suppressScrollSample = true;
        try {
            prependFn();
            var delta = scroller.scrollHeight - prevHeight;
            if (delta > 0) {
                scroller.scrollTop = prevTop + delta;
                this.follow.sampledTop = scroller.scrollTop;
            }
        } finally {
            this.suppressScrollSample = false;
        }
        this.reportNow();
    };

    global.SmathScroll = {
        ScrollFollow: ScrollFollow,
        ChatScrollManager: ChatScrollManager,
        scrollMetrics: scrollMetrics
    };
})(window);
