(function () {
    const overlay = document.getElementById('global-loading-overlay');
    if (!overlay) {
        return;
    }

    const SHOW_DELAY_MS = 180;
    const MINIMUM_VISIBLE_MS = 350;
    let activeActions = 0;
    let shownAt = 0;
    let showTimer;
    let hideTimer;
    let unlockTimer;
    let backgroundBlocked = false;
    let previousFocus = null;
    let inertStates = [];

    function blockBackground() {
        if (backgroundBlocked) {
            return;
        }
        backgroundBlocked = true;
        previousFocus = document.activeElement;
        document.documentElement.classList.add('global-loading-active');
        document.body.classList.add('global-loading-active');

        Array.from(overlay.parentElement.children).forEach(function (element) {
            if (element === overlay) {
                return;
            }
            inertStates.push({ element: element, wasInert: element.inert });
            element.inert = true;
        });

        const card = overlay.querySelector('.global-loading-card');
        if (card) {
            card.focus({ preventScroll: true });
        }
    }

    function unblockBackground() {
        if (!backgroundBlocked || activeActions > 0 || overlay.classList.contains('is-visible')) {
            return;
        }
        backgroundBlocked = false;
        document.documentElement.classList.remove('global-loading-active');
        document.body.classList.remove('global-loading-active');
        inertStates.forEach(function (state) {
            if (state.element.isConnected) {
                state.element.inert = state.wasInert;
            }
        });
        inertStates = [];

        if (previousFocus && previousFocus.isConnected && typeof previousFocus.focus === 'function') {
            previousFocus.focus({ preventScroll: true });
        }
        previousFocus = null;
    }

    function scheduleUnblock(delay) {
        clearTimeout(unlockTimer);
        unlockTimer = setTimeout(unblockBackground, delay);
    }

    function showOverlay() {
        if (activeActions === 0) {
            return;
        }
        clearTimeout(unlockTimer);
        blockBackground();
        overlay.classList.add('is-visible');
        overlay.setAttribute('aria-hidden', 'false');
        overlay.setAttribute('aria-busy', 'true');
        shownAt = Date.now();
    }

    function beginLoading(immediate) {
        activeActions += 1;
        clearTimeout(hideTimer);

        if (activeActions === 1) {
            if (immediate) {
                clearTimeout(showTimer);
                showOverlay();
            } else {
                showTimer = setTimeout(showOverlay, SHOW_DELAY_MS);
            }
        }

        let completed = false;
        return function finishLoading() {
            if (completed) {
                return;
            }
            completed = true;
            activeActions = Math.max(0, activeActions - 1);

            if (activeActions > 0) {
                return;
            }

            clearTimeout(showTimer);
            if (!overlay.classList.contains('is-visible')) {
                if (backgroundBlocked) {
                    scheduleUnblock(220);
                }
                return;
            }

            const remainingVisibleTime = Math.max(0, MINIMUM_VISIBLE_MS - (Date.now() - shownAt));
            hideTimer = setTimeout(function () {
                if (activeActions === 0) {
                    overlay.classList.remove('is-visible');
                    overlay.setAttribute('aria-hidden', 'true');
                    overlay.setAttribute('aria-busy', 'false');
                    scheduleUnblock(220);
                }
            }, remainingVisibleTime);
        };
    }

    function isInternalNavigation(link, event) {
        if (!link || link.hasAttribute('download') || (link.target && link.target !== '_self')) {
            return false;
        }
        if (event && (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey || event.button !== 0)) {
            return false;
        }

        let destination;
        try {
            destination = new URL(link.href, window.location.href);
        } catch (error) {
            return false;
        }

        if (destination.protocol !== 'http:' && destination.protocol !== 'https:') {
            return false;
        }

        return !(destination.origin === window.location.origin
            && destination.pathname === window.location.pathname
            && destination.search === window.location.search
            && destination.hash);
    }

    document.addEventListener('click', function (event) {
        const link = event.target.closest('a[href]');
        if (link && !event.defaultPrevented && isInternalNavigation(link, event)) {
            beginLoading(true);
            return;
        }

        const button = event.target.closest('button[onclick], [role="button"][onclick]');
        if (button && !event.defaultPrevented
                && /\b(?:window\.)?location(?:\.href)?\s*(?:=|\.assign\(|\.replace\()/i.test(button.getAttribute('onclick'))) {
            beginLoading(true);
        }
    });

    document.addEventListener('submit', function (event) {
        if (!event.defaultPrevented && event.target.method !== 'dialog') {
            beginLoading(true);
        }
    });

    if (typeof window.fetch === 'function') {
        const originalFetch = window.fetch;
        window.fetch = function (input, init) {
            try {
                const requestHeaders = new Headers(init && init.headers
                    ? init.headers
                    : input instanceof Request ? input.headers : undefined);
                if (requestHeaders.get('X-Skip-Global-Loading') === 'true') {
                    return originalFetch.apply(this, arguments);
                }
            } catch (error) {
                // Si no se pueden inspeccionar las cabeceras, conservar el indicador normal.
            }
            const finishLoading = beginLoading();
            try {
                return originalFetch.apply(this, arguments).finally(finishLoading);
            } catch (error) {
                finishLoading();
                throw error;
            }
        };

        window.transcaribeDownloadFile = async function (url) {
            const finishLoading = beginLoading();
            let objectUrl;

            try {
                const response = await originalFetch.call(window, url, { credentials: 'same-origin' });
                if (!response.ok) {
                    throw new Error('El servidor respondió con estado ' + response.status + '.');
                }

                const blob = await response.blob();
                const contentDisposition = response.headers.get('Content-Disposition') || '';
                const encodedFilename = contentDisposition.match(/filename\*\s*=\s*UTF-8''([^;]+)/i);
                const plainFilename = contentDisposition.match(/filename\s*=\s*"([^"]+)"|filename\s*=\s*([^;]+)/i);
                let filename = 'reporte.xlsx';

                if (encodedFilename) {
                    filename = decodeURIComponent(encodedFilename[1].trim());
                } else if (plainFilename) {
                    filename = (plainFilename[1] || plainFilename[2]).trim();
                }

                filename = filename.replace(/[\\/:*?"<>|]/g, '_');
                objectUrl = URL.createObjectURL(blob);
                const link = document.createElement('a');
                link.href = objectUrl;
                link.download = filename;
                link.style.display = 'none';
                document.body.appendChild(link);
                link.click();
                link.remove();
            } catch (error) {
                console.error('No se pudo descargar el reporte.', error);
                window.alert('No se pudo generar o descargar el reporte. Inténtalo de nuevo.');
            } finally {
                finishLoading();
                if (objectUrl) {
                    setTimeout(function () {
                        URL.revokeObjectURL(objectUrl);
                    }, 1000);
                }
            }
        };
    }

    if (window.XMLHttpRequest) {
        const originalSend = XMLHttpRequest.prototype.send;
        XMLHttpRequest.prototype.send = function () {
            const finishLoading = beginLoading();
            this.addEventListener('loadend', finishLoading, { once: true });
            try {
                return originalSend.apply(this, arguments);
            } catch (error) {
                finishLoading();
                throw error;
            }
        };
    }

    window.addEventListener('pageshow', function (event) {
        if (event.persisted || activeActions > 0 || overlay.classList.contains('is-visible')) {
            activeActions = 0;
            clearTimeout(showTimer);
            clearTimeout(hideTimer);
            clearTimeout(unlockTimer);
            overlay.classList.remove('is-visible');
            overlay.setAttribute('aria-hidden', 'true');
            overlay.setAttribute('aria-busy', 'false');
            scheduleUnblock(0);
        }
    });
})();
