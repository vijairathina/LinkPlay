(function () {
    const MODAL_ID = 'linkplay-install-modal';

    const DEFAULT_PACKAGES = [
        {
            id: 'android_tv',
            icon: '📺',
            name: 'Android TV',
            version: '1.1.6',
            subtitle: 'Google TV / Android TV Box / RPi4',
            filename: 'LinkPlay-AndroidTV.apk',
            downloadUrl: '/LinkPlayTV.apk',
            sizeFormatted: 'APK',
            available: true
        },
        {
            id: 'android_tv_tailscale',
            icon: '🛡️',
            name: 'Android TV (Tailscale)',
            version: '1.1.6-tailscale',
            subtitle: 'Built-in Tailscale VPN • Remote Access',
            filename: 'LinkPlay-AndroidTV-Tailscale.apk',
            downloadUrl: '/LinkPlayTV-Tailscale.apk',
            sizeFormatted: 'APK',
            available: true
        },
        {
            id: 'android_phone',
            icon: '📱',
            name: 'Android Phone',
            version: '1.1.6',
            subtitle: 'Mobile App + Companion Sender',
            filename: 'LinkPlay-Phone.apk',
            downloadUrl: '/LinkPlay.apk',
            sizeFormatted: 'APK',
            available: true
        },
        {
            id: 'android_phone_tailscale',
            icon: '🛡️',
            name: 'Android Phone (Tailscale)',
            version: '1.1.6-tailscale',
            subtitle: 'Built-in Tailscale VPN • Remote Access',
            filename: 'LinkPlay-Phone-Tailscale.apk',
            downloadUrl: '/LinkPlay-Tailscale.apk',
            sizeFormatted: 'APK',
            available: true
        },
        {
            id: 'samsung_tv',
            icon: '🖥️',
            name: 'Samsung TV',
            version: '1.1.9',
            subtitle: 'Tizen OS Package (.wgt)',
            filename: 'LinkPlay-SamsungTV.wgt',
            downloadUrl: '/TVFileHub.wgt',
            sizeFormatted: 'WGT',
            available: true
        }
    ];

    const ICON_MAP = {
        android_tv: '📺',
        android_tv_tailscale: '🛡️',
        android_phone: '📱',
        android_phone_tailscale: '🛡️',
        samsung_tv: '🖥️'
    };

    function ensureStyles() {
        if (document.getElementById('linkplay-install-modal-style')) return;
        const style = document.createElement('style');
        style.id = 'linkplay-install-modal-style';
        style.textContent = `
            #${MODAL_ID} {
                position: fixed;
                inset: 0;
                z-index: 9999;
                display: none;
                align-items: center;
                justify-content: center;
                background: rgba(5, 8, 18, 0.78);
                backdrop-filter: blur(10px);
                padding: 16px;
            }
            #${MODAL_ID}.open {
                display: flex;
            }
            .lp-install-box {
                width: 100%;
                max-width: 560px;
                background: linear-gradient(160deg, #13192b 0%, #0b0f1c 100%);
                border: 1px solid rgba(0, 242, 254, 0.3);
                border-radius: 18px;
                box-shadow: 0 24px 60px rgba(0, 0, 0, 0.65);
                overflow: hidden;
                color: #f8fafc;
                font-family: inherit;
            }
            .lp-install-header {
                display: flex;
                align-items: center;
                justify-content: space-between;
                padding: 18px 22px;
                border-bottom: 1px solid rgba(255, 255, 255, 0.08);
            }
            .lp-install-title {
                font-size: 18px;
                font-weight: 700;
                display: flex;
                align-items: center;
                gap: 10px;
            }
            .lp-install-sub {
                font-size: 12px;
                color: #94a3b8;
                margin-top: 2px;
            }
            .lp-install-close {
                background: rgba(255, 255, 255, 0.08);
                border: 1px solid rgba(255, 255, 255, 0.12);
                color: #e2e8f0;
                width: 34px;
                height: 34px;
                border-radius: 10px;
                cursor: pointer;
                font-size: 16px;
            }
            .lp-install-close:hover {
                background: rgba(255, 255, 255, 0.16);
            }
            .lp-install-list {
                padding: 18px 22px 22px;
                display: flex;
                flex-direction: column;
                gap: 12px;
            }
            .lp-pkg-card {
                display: flex;
                align-items: center;
                justify-content: space-between;
                gap: 14px;
                padding: 14px 16px;
                border-radius: 14px;
                background: rgba(255, 255, 255, 0.04);
                border: 1px solid rgba(255, 255, 255, 0.1);
                transition: border-color 0.2s, background 0.2s;
            }
            .lp-pkg-card:hover {
                border-color: rgba(0, 242, 254, 0.55);
                background: rgba(0, 242, 254, 0.06);
            }
            .lp-pkg-left {
                display: flex;
                align-items: center;
                gap: 14px;
                min-width: 0;
            }
            .lp-pkg-icon {
                width: 44px;
                height: 44px;
                border-radius: 12px;
                background: rgba(0, 242, 254, 0.12);
                border: 1px solid rgba(0, 242, 254, 0.25);
                display: flex;
                align-items: center;
                justify-content: center;
                font-size: 22px;
                flex-shrink: 0;
            }
            .lp-pkg-name {
                font-size: 15px;
                font-weight: 700;
                color: #ffffff;
                display: flex;
                align-items: center;
                gap: 7px;
                flex-wrap: wrap;
            }
            .lp-pkg-ver {
                font-size: 11px;
                font-weight: 700;
                color: #00f2fe;
                background: rgba(0, 242, 254, 0.12);
                border: 1px solid rgba(0, 242, 254, 0.28);
                border-radius: 6px;
                padding: 1px 6px;
                line-height: 1.4;
            }
            .lp-pkg-meta {
                font-size: 12px;
                color: #94a3b8;
                margin-top: 2px;
            }
            .lp-pkg-date {
                font-size: 11px;
                color: #64748b;
                margin-top: 3px;
            }
            .lp-pkg-btn {
                display: inline-flex;
                align-items: center;
                gap: 6px;
                padding: 9px 15px;
                border-radius: 10px;
                background: linear-gradient(135deg, #00f2fe 0%, #4facfe 100%);
                color: #06101e;
                font-size: 13px;
                font-weight: 700;
                text-decoration: none;
                flex-shrink: 0;
                cursor: pointer;
                border: none;
            }
            .lp-pkg-btn.disabled {
                opacity: 0.45;
                pointer-events: none;
                background: #334155;
                color: #cbd5e1;
            }
        `;
        document.head.appendChild(style);
    }

    function ensureModal() {
        ensureStyles();
        let el = document.getElementById(MODAL_ID);
        if (el) return el;

        el = document.createElement('div');
        el.id = MODAL_ID;
        el.innerHTML = `
            <div class="lp-install-box" role="dialog" aria-modal="true" aria-labelledby="lp-install-title">
                <div class="lp-install-header">
                    <div>
                        <div class="lp-install-title" id="lp-install-title">📦 Install LinkPlay</div>
                        <div class="lp-install-sub">Choose your device platform to download the installer package</div>
                    </div>
                    <button type="button" class="lp-install-close" id="lp-install-close" aria-label="Close">✕</button>
                </div>
                <div class="lp-install-list" id="lp-install-list"></div>
            </div>
        `;
        document.body.appendChild(el);

        el.addEventListener('click', (e) => {
            if (e.target === el) closeInstallModal();
        });
        document.getElementById('lp-install-close').addEventListener('click', closeInstallModal);
        document.addEventListener('keydown', (e) => {
            if (e.key === 'Escape' && el.classList.contains('open')) closeInstallModal();
        });
        return el;
    }

    function formatPkgDate(pkg) {
        if (pkg.modifiedTimestamp && pkg.modifiedTimestamp > 0) {
            try {
                const d = new Date(pkg.modifiedTimestamp);
                if (!isNaN(d.getTime())) {
                    return d.toLocaleString(undefined, {
                        day: '2-digit',
                        month: 'short',
                        year: 'numeric',
                        hour: '2-digit',
                        minute: '2-digit'
                    });
                }
            } catch (e) {}
        }
        return pkg.modifiedFormatted || '';
    }

    function renderPackages(packages) {
        const list = document.getElementById('lp-install-list');
        if (!list) return;
        list.innerHTML = packages.map((pkg) => {
            const icon = pkg.icon || ICON_MAP[pkg.id] || '📦';
            const btnClass = pkg.available === false ? 'lp-pkg-btn disabled' : 'lp-pkg-btn';
            const btnLabel = pkg.available === false ? 'Unavailable' : '⬇ Download';
            const versionBadge = pkg.version ? `<span class="lp-pkg-ver">v${pkg.version}</span>` : '';
            const dateStr = formatPkgDate(pkg);
            const dateLine = dateStr ? `<div class="lp-pkg-date">Updated: ${dateStr}</div>` : '';
            return `
                <div class="lp-pkg-card">
                    <div class="lp-pkg-left">
                        <div class="lp-pkg-icon">${icon}</div>
                        <div>
                            <div class="lp-pkg-name">${pkg.name}${versionBadge}</div>
                            <div class="lp-pkg-meta">${pkg.subtitle} • ${pkg.filename} (${pkg.sizeFormatted})</div>
                            ${dateLine}
                        </div>
                    </div>
                    <a href="${pkg.downloadUrl}" class="${btnClass}" download="${pkg.filename}">${btnLabel}</a>
                </div>
            `;
        }).join('');
    }

    window.openInstallModal = function () {
        const el = ensureModal();
        renderPackages(DEFAULT_PACKAGES);
        el.classList.add('open');

        fetch('/api/packages')
            .then((r) => (r.ok ? r.json() : null))
            .then((data) => {
                if (data && Array.isArray(data.packages) && data.packages.length > 0) {
                    renderPackages(data.packages);
                }
            })
            .catch(() => {});
    };

    window.closeInstallModal = function () {
        const el = document.getElementById(MODAL_ID);
        if (el) el.classList.remove('open');
    };
})();
