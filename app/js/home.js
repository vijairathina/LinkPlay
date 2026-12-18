/**
 * Home Launcher & Dashboard for Samsung Tizen TV
 * Optimized for low-latency D-pad navigation and 4K Crystal UHD.
 * Features:
 * - Dynamic Hero Spotlight: shows Last Played movie (with Continue Watch & Play from Start)
 *   or Last Downloaded movie on fresh installs.
 * - Continue Watching & Recent Media Carousel (directly below hero)
 * - Quick Launch Tiles (moved down below media)
 * - Storage Health & Companion Bridge Network Gauges
 */

window.HomeLauncher = (function() {
    'use strict';

    let currentSpotlightItem = null;
    let cachedHistory = [];
    let isFetching = false;
    let listenersBound = false;
    let startupRetryCount = 0;
    let startupRetryTimer = null;

    function init() {
        console.log('[HomeLauncher] Initializing TV Home Dashboard...');
        setupEventListeners();
        refresh();
    }

    function setupEventListeners() {
        if (listenersBound) return;
        listenersBound = true;

        // Quick Launch Tile Clicks
        const tilePlayer = document.getElementById('home-tile-player');
        const tileReceiver = document.getElementById('home-tile-receiver');
        const tileFileManager = document.getElementById('home-tile-filemanager');

        if (tilePlayer) {
            tilePlayer.addEventListener('click', function(e) {
                if (e) e.stopPropagation();
                if (window.App && window.App.switchView) window.App.switchView('player', true);
            });
        }
        if (tileReceiver) {
            tileReceiver.addEventListener('click', function(e) {
                if (e) e.stopPropagation();
                if (window.App && window.App.switchView) window.App.switchView('receiver', true);
            });
        }
        if (tileFileManager) {
            tileFileManager.addEventListener('click', function(e) {
                if (e) e.stopPropagation();
                if (window.App && window.App.switchView) window.App.switchView('filemanager', true);
            });
        }

        // Hero Action Buttons
        const heroPlayBtn = document.getElementById('hero-btn-play');
        const heroSecondaryBtn = document.getElementById('hero-btn-secondary');

        if (heroPlayBtn) {
            heroPlayBtn.addEventListener('click', function(e) {
                if (e) e.stopPropagation();
                playSpotlight(false);
            });
        }
        if (heroSecondaryBtn) {
            heroSecondaryBtn.addEventListener('click', function(e) {
                if (e) e.stopPropagation();
                if (!currentSpotlightItem) determineAndRenderSpotlight();
                if (currentSpotlightItem && currentSpotlightItem.resumeSec > 3) {
                    playSpotlight(true); // Play from Start
                } else if (window.App && window.App.switchView) {
                    window.App.switchView('player', true);
                }
            });
        }
    }

    function refresh() {
        setupEventListeners();
        loadHistoryData();
        renderStorageHealth();
        renderSystemStatus();
    }

    function getResumePoints() {
        try {
            const raw = localStorage.getItem('tvhub_resume_points');
            return raw ? JSON.parse(raw) : {};
        } catch (e) {
            return {};
        }
    }

    function getLastPlayedRecord() {
        try {
            const raw = localStorage.getItem('tvhub_last_played');
            return raw ? JSON.parse(raw) : null;
        } catch (e) {
            return null;
        }
    }

    function formatTime(seconds) {
        if (!seconds || isNaN(seconds) || seconds < 0) return '0:00';
        const mins = Math.floor(seconds / 60);
        const secs = Math.floor(seconds % 60);
        return `${mins}:${secs < 10 ? '0' : ''}${secs}`;
    }

    function cleanTitle(filename) {
        if (!filename) return 'Live Media Stream';
        let name = filename.replace(/^www\.[a-zA-Z0-9.\-_]+\s*-\s*/i, '');
        name = name.replace(/\.(mkv|mp4|avi|mov|webm|torrent|ts)$/i, '');
        name = name.replace(/-\s*\(.*?AAC.*?\)/gi, '');
        name = name.replace(/\[.*?\]/g, '').replace(/\(.*?\)/g, (match) => {
            return /^\(\d{4}\)$/.test(match) ? match : '';
        });
        name = name.replace(/\s+/g, ' ').trim();
        return name || filename;
    }

    function normalizeTitleKey(raw) {
        if (!raw) return '';
        return cleanTitle(String(raw))
            .toLowerCase()
            .replace(/[^a-z0-9]+/g, ' ')
            .trim();
    }

    function mergeUniqueHistoryItem(list, item) {
        if (!item) return;
        const nameKey = (item.name || item.filename || '').toLowerCase().trim();
        const normKey = normalizeTitleKey(item.cleanTitle || item.name || item.filename);
        const existingIdx = list.findIndex(c => {
            const cName = (c.name || c.filename || '').toLowerCase().trim();
            const cNorm = normalizeTitleKey(c.cleanTitle || c.name || c.filename);
            return (nameKey && cName === nameKey) || (normKey && normKey.length > 2 && cNorm === normKey);
        });
        if (existingIdx === -1) {
            list.push(item);
        } else {
            const existing = list[existingIdx];
            // Prefer non-downloading / non-torrent entries, or update missing metadata
            if (existing.isDownloading && !item.isDownloading) {
                list[existingIdx] = item;
            } else if (!existing.streamUrl && item.streamUrl) {
                existing.streamUrl = item.streamUrl;
            }
        }
    }

    function playActiveDownloadingItem(item, displayTitle, resumeSec) {
        const title = displayTitle || cleanTitle(item.cleanTitle || item.name);
        const hasSpecificActiveStream = Boolean(
            item.isActiveStream &&
            item.streamUrl &&
            !item.streamUrl.toLowerCase().endsWith('.torrent') &&
            !item.streamUrl.endsWith(':8889') &&
            !item.streamUrl.endsWith(':8889/')
        );

        if (hasSpecificActiveStream && !(item.episodes && item.episodes.length > 1)) {
            if (window.Player && window.Player.openMedia) {
                window.Player.openMedia(item.streamUrl, item.name || title, item.subtitleUrl, {
                    resumeTime: resumeSec || 0
                });
            }
            return;
        }

        const srvUrl = window.getServerBaseUrl ? window.getServerBaseUrl() : 'http://192.168.0.14:8080';
        fetch(`${srvUrl}/api/prioritize?file=${encodeURIComponent(item.name)}`)
            .then(res => res.json())
            .then(data => {
                if (item.episodes && item.episodes.length > 1) {
                    if (window.App) window.App.switchView('player');
                    const playerModule = window.VideoPlayer || window.Amnis;
                    if (playerModule && playerModule.openEpisodesDialog) {
                        setTimeout(() => playerModule.openEpisodesDialog(item), 300);
                    }
                    return;
                }
                let finalUrl = (data && data.streamUrl) ? data.streamUrl : item.streamUrl;
                if (finalUrl && (finalUrl.endsWith(':8889') || finalUrl.endsWith(':8889/'))) {
                    finalUrl = finalUrl.replace(/\/?$/, '/0');
                }
                if (finalUrl && !finalUrl.toLowerCase().endsWith('.torrent') && window.Player && window.Player.openMedia) {
                    window.Player.openMedia(finalUrl, item.name || title, item.subtitleUrl, {
                        resumeTime: resumeSec || 0
                    });
                } else if (window.FileReceiver && window.FileReceiver.showToast) {
                    window.FileReceiver.showToast('Prioritized! Waiting for stream buffer...');
                }
            })
            .catch(err => {
                console.warn('[HomeLauncher] playActiveDownloadingItem error:', err);
                if (window.FileReceiver && window.FileReceiver.showToast) {
                    window.FileReceiver.showToast('Unable to start active stream');
                }
            });
    }

    function getSavedHistorySafe() {
        try {
            const raw = localStorage.getItem('tvfilehub_received_history_v2');
            if (raw) {
                const parsed = JSON.parse(raw);
                if (Array.isArray(parsed)) return parsed;
            }
        } catch (e) {}
        return [];
    }

    function applyServerData(data) {
        if (!data) return;
        const availableMovies = Array.isArray(data.available_movies) ? data.available_movies : [];
        const downloadingItems = Array.isArray(data.currently_downloading) ? data.currently_downloading : [];

        try {
            localStorage.setItem('linkplay_tizen_server_cache_v1', JSON.stringify({
                available_movies: availableMovies,
                currently_downloading: downloadingItems,
                updatedAt: Date.now()
            }));
        } catch (e) {}

        const validatedMovies = availableMovies.map(m => ({
            name: m.name,
            cleanTitle: m.clean_title || cleanTitle(m.name),
            size: m.size || 0,
            sizeFormatted: m.size_formatted || '',
            isUsb: false,
            isTorrent: false,
            isVideo: true,
            streamUrl: m.stream_url
        }));

        const validatedDownloads = downloadingItems.map(d => ({
            name: d.name,
            cleanTitle: d.clean_title || cleanTitle(d.name),
            size: d.size || 0,
            sizeFormatted: d.total || d.size_formatted || (d.progress !== undefined ? `${Math.round(d.progress)}% Downloading` : 'Downloading'),
            isUsb: false,
            isTorrent: false,
            isVideo: true,
            isDownloading: true,
            isActiveStream: Boolean(d.is_active_stream),
            episodes: d.episodes || null,
            streamUrl: d.stream_url || ''
        }));

        const savedHistory = getSavedHistorySafe();
        const cleanedSaved = savedHistory.filter(h => {
            const hName = (h.name || h.filename || '').toLowerCase();
            const hNorm = normalizeTitleKey(h.name || h.filename);
            const onPi = availableMovies.some(m => (m.name || '').toLowerCase() === hName || (hNorm && normalizeTitleKey(m.name) === hNorm)) ||
                         downloadingItems.some(d => (d.name || '').toLowerCase() === hName || (hNorm && normalizeTitleKey(d.name) === hNorm));
            return onPi || Boolean(h.isUsb);
        });

        cachedHistory = [];
        validatedMovies.forEach(item => mergeUniqueHistoryItem(cachedHistory, item));
        validatedDownloads.forEach(item => mergeUniqueHistoryItem(cachedHistory, item));
        cleanedSaved.forEach(item => mergeUniqueHistoryItem(cachedHistory, item));

        determineAndRenderSpotlight();
        renderContinueWatching();
    }

    function loadHistoryData() {
        const savedHistory = getSavedHistorySafe();

        let cachedServerMovies = [];
        let cachedServerDownloads = [];
        try {
            const srvRaw = localStorage.getItem('linkplay_tizen_server_cache_v1');
            if (srvRaw) {
                const srvParsed = JSON.parse(srvRaw);
                if (srvParsed && Array.isArray(srvParsed.available_movies)) {
                    cachedServerMovies = srvParsed.available_movies.map(m => ({
                        name: m.name,
                        cleanTitle: m.clean_title || cleanTitle(m.name),
                        size: m.size || 0,
                        sizeFormatted: m.size_formatted || '',
                        isUsb: false,
                        isTorrent: false,
                        isVideo: true,
                        streamUrl: m.stream_url
                    }));
                }
                if (srvParsed && Array.isArray(srvParsed.currently_downloading)) {
                    cachedServerDownloads = srvParsed.currently_downloading.map(d => ({
                        name: d.name,
                        cleanTitle: d.clean_title || cleanTitle(d.name),
                        size: d.size || 0,
                        sizeFormatted: d.total || d.size_formatted || 'Downloading',
                        isUsb: false,
                        isTorrent: false,
                        isVideo: true,
                        isDownloading: true,
                        isActiveStream: Boolean(d.is_active_stream),
                        episodes: d.episodes || null,
                        streamUrl: d.stream_url || ''
                    }));
                }
            }
        } catch (e) {}

        // Render immediately from localStorage at startup so Continue Watch & Hero appear with 0ms delay!
        cachedHistory = [];
        cachedServerMovies.forEach(item => mergeUniqueHistoryItem(cachedHistory, item));
        cachedServerDownloads.forEach(item => mergeUniqueHistoryItem(cachedHistory, item));
        savedHistory.filter(h => h.isUsb || (h.streamUrl && h.streamUrl.length > 5) || h.name || h.filename).forEach(item => {
            mergeUniqueHistoryItem(cachedHistory, item);
        });
        determineAndRenderSpotlight();
        renderContinueWatching();

        if (isFetching) return;
        isFetching = true;

        const srvUrl = window.getServerBaseUrl ? window.getServerBaseUrl() : 'http://192.168.0.14:8080';
        let settled = false;
        const safetyTimer = setTimeout(() => {
            if (!settled) {
                settled = true;
                isFetching = false;
            }
        }, 5000);

        // Fetch completed movies from Server hub
        fetch(`${srvUrl}/api/downloads`, { cache: 'no-cache' })
            .then(res => res.json())
            .then(data => {
                if (!settled) {
                    settled = true;
                    clearTimeout(safetyTimer);
                    isFetching = false;
                }
                startupRetryCount = 0;
                if (startupRetryTimer) {
                    clearTimeout(startupRetryTimer);
                    startupRetryTimer = null;
                }
                applyServerData(data);
            })
            .catch(() => {
                if (!settled) {
                    settled = true;
                    clearTimeout(safetyTimer);
                    isFetching = false;
                }
                // Offline fallback: preserve cached server movies + local/USB history
                cachedHistory = [...cachedServerMovies];
                savedHistory.filter(h => h.isUsb || (h.streamUrl && h.streamUrl.length > 5)).forEach(item => {
                    const key = (item.name || item.filename || '').toLowerCase();
                    if (key && !cachedHistory.some(c => (c.name || '').toLowerCase() === key)) {
                        cachedHistory.push(item);
                    }
                });
                determineAndRenderSpotlight();
                renderContinueWatching();

                // Retry automatically on cold start in case TV network was still initializing
                if (startupRetryCount < 3 && !startupRetryTimer) {
                    startupRetryCount++;
                    startupRetryTimer = setTimeout(() => {
                        startupRetryTimer = null;
                        loadHistoryData();
                    }, 2000);
                }
            });
    }

    function findMatchingHistoryItem(key) {
        if (!key) return null;
        const rawKey = key.toLowerCase().trim();
        const cleanKey = cleanTitle(key).toLowerCase().trim();
        return cachedHistory.find(c => {
            const cName = (c.name || '').toLowerCase().trim();
            const cClean = cleanTitle(c.cleanTitle || c.name || '').toLowerCase().trim();
            return cName === rawKey ||
                   cClean === cleanKey ||
                   (cleanKey.length > 2 && cClean.includes(cleanKey)) ||
                   (cleanKey.length > 2 && cleanKey.includes(cClean)) ||
                   (rawKey.length > 2 && cName.includes(rawKey)) ||
                   (rawKey.length > 2 && rawKey.includes(cName));
        });
    }

    function resolveStreamUrl(item, fallbackName) {
        const srvUrl = window.getServerBaseUrl ? window.getServerBaseUrl() : 'http://192.168.0.14:8080';
        const name = (item && (item.name || item.title)) || fallbackName;
        const matching = name ? findMatchingHistoryItem(name) : null;

        // 1. Prefer fresh live streamUrl from server catalog if matched
        if (matching && matching.streamUrl && (matching.streamUrl.startsWith('http://') || matching.streamUrl.startsWith('https://'))) {
            return matching.streamUrl;
        }
        // 2. Otherwise use item's saved streamUrl
        if (item && item.streamUrl) {
            if (item.streamUrl.startsWith('http://') || item.streamUrl.startsWith('https://') || item.streamUrl.startsWith('file://')) {
                return item.streamUrl;
            }
            if (item.streamUrl.startsWith('/')) {
                return `${srvUrl}${item.streamUrl}`;
            }
        }
        if (item && item.path) return item.path;

        if (name) {
            const rawFilename = matching ? matching.name : name;
            return `${srvUrl}/files/${encodeURIComponent(rawFilename)}`;
        }
        return '';
    }

    function determineAndRenderSpotlight() {
        const resumeMap = getResumePoints();
        const lastPlayed = getLastPlayedRecord();

        let spotlight = null;

        // 1. Priority: Last Played Movie
        if (lastPlayed && (lastPlayed.streamUrl || lastPlayed.name || lastPlayed.title)) {
            const resumeKey = lastPlayed.name || lastPlayed.title;
            let rEntry = resumeMap[resumeKey];
            if (!rEntry) {
                const found = Object.entries(resumeMap).find(([k]) => {
                    return k.toLowerCase() === (resumeKey || '').toLowerCase() ||
                           cleanTitle(k).toLowerCase() === cleanTitle(resumeKey).toLowerCase();
                });
                if (found) rEntry = found[1];
            }
            const rSec = (rEntry && rEntry.time) ? rEntry.time : (typeof rEntry === 'number' ? rEntry : (lastPlayed.time || 0));

            const matching = findMatchingHistoryItem(lastPlayed.name || lastPlayed.title);
            const resolvedUrl = resolveStreamUrl(lastPlayed, (matching ? matching.name : lastPlayed.name));

            spotlight = {
                name: (matching && matching.name) || lastPlayed.name || lastPlayed.title,
                cleanTitle: cleanTitle(lastPlayed.title || lastPlayed.name || (matching && matching.name)),
                streamUrl: resolvedUrl || (matching ? matching.streamUrl : ''),
                subtitleUrl: lastPlayed.subtitleUrl || '',
                size: (matching && matching.size) ? matching.size : (lastPlayed.size || 0),
                sizeFormatted: (matching && matching.sizeFormatted) ? matching.sizeFormatted : '',
                isLastPlayed: true,
                resumeSec: rSec,
                isUsb: matching ? matching.isUsb : Boolean(lastPlayed.isUsb)
            };
        }

        // Check if resumeMap has a more recent resume point
        if (!spotlight || spotlight.resumeSec <= 0) {
            let topResumeKey = null;
            let topResumeEntry = null;
            let topUpdated = 0;
            for (const [key, val] of Object.entries(resumeMap)) {
                if (val && typeof val === 'object' && val.time > 5) {
                    if ((val.updatedAt || 0) > topUpdated) {
                        topUpdated = val.updatedAt || 0;
                        topResumeKey = key;
                        topResumeEntry = val;
                    }
                }
            }
            if (topResumeKey && topResumeEntry) {
                const matching = findMatchingHistoryItem(topResumeKey);
                const resolvedUrl = topResumeEntry.streamUrl || resolveStreamUrl(matching, topResumeKey);
                spotlight = {
                    name: (matching && matching.name) || topResumeKey,
                    cleanTitle: cleanTitle(topResumeKey),
                    streamUrl: resolvedUrl || (matching ? matching.streamUrl : ''),
                    subtitleUrl: '',
                    size: matching ? matching.size : 0,
                    sizeFormatted: matching ? matching.sizeFormatted : '',
                    isLastPlayed: true,
                    resumeSec: topResumeEntry.time,
                    isUsb: matching ? matching.isUsb : false
                };
            }
        }

        // 2. Fallback for First-Time Users: Last Downloaded Show
        if (!spotlight && cachedHistory.length > 0) {
            const lastDownloaded = cachedHistory[0]; // Server's newest/top completed movie
            spotlight = {
                name: lastDownloaded.name,
                cleanTitle: lastDownloaded.cleanTitle || cleanTitle(lastDownloaded.name),
                streamUrl: resolveStreamUrl(lastDownloaded, lastDownloaded.name),
                subtitleUrl: '',
                size: lastDownloaded.size || 0,
                sizeFormatted: lastDownloaded.sizeFormatted || '',
                isLastDownloaded: true,
                resumeSec: 0,
                isUsb: lastDownloaded.isUsb
            };
        }

        currentSpotlightItem = spotlight;
        renderSpotlightUI();
    }

    function renderSpotlightUI() {
        const titleEl = document.getElementById('hero-title');
        const descEl = document.getElementById('hero-desc');
        const badgesContainer = document.getElementById('hero-badges');
        const playBtn = document.getElementById('hero-btn-play');
        const playBtnIcon = document.getElementById('hero-play-icon');
        const playBtnText = document.getElementById('hero-play-text');
        const secondaryBtn = document.getElementById('hero-btn-secondary');
        const secondaryBtnIcon = document.getElementById('hero-secondary-icon');
        const secondaryBtnText = document.getElementById('hero-secondary-text');

        if (!currentSpotlightItem) {
            // Default Welcome Hero
            if (titleEl) titleEl.textContent = 'LinkPlay';
            if (descEl) descEl.textContent = 'High-Performance Media Hub • Wireless Phone Transfer • Seamless Video Streaming';
            if (badgesContainer) {
                badgesContainer.innerHTML = `
                    <span class="hero-badge badge-accent">★ WELCOME</span>
                    <span class="hero-badge">AVPLAY 4K</span>
                    <span class="hero-badge">USB READY</span>
                `;
            }
            if (playBtnIcon) playBtnIcon.textContent = '🎬';
            if (playBtnText) playBtnText.textContent = 'Open Video Player';
            if (secondaryBtnIcon) secondaryBtnIcon.textContent = '📥';
            if (secondaryBtnText) secondaryBtnText.textContent = 'Wireless Receiver';
            return;
        }

        const item = currentSpotlightItem;
        const title = item.cleanTitle || cleanTitle(item.name);
        const hasResume = item.resumeSec > 3;

        if (titleEl) titleEl.textContent = title;

        const sizeStr = item.sizeFormatted || (item.size && window.TVFilesystem ? window.TVFilesystem.formatBytes(item.size) : 'Ready to Stream');
        const locStr = item.isUsb ? 'USB Drive' : 'Server Storage';

        if (descEl) {
            if (hasResume) {
                descEl.textContent = `${sizeStr} • Stored on ${locStr} • Saved Resume Point: ${formatTime(item.resumeSec)}`;
            } else if (item.isLastPlayed) {
                descEl.textContent = `${sizeStr} • Stored on ${locStr} • Recently Played • High-Fidelity AVPlay Engine`;
            } else {
                descEl.textContent = `${sizeStr} • Stored on ${locStr} • Latest Download • High-Fidelity AVPlay Engine`;
            }
        }

        if (badgesContainer) {
            if (hasResume) {
                badgesContainer.innerHTML = `
                    <span class="hero-badge badge-accent">★ CONTINUE WATCHING</span>
                    <span class="hero-badge">${item.isUsb ? 'USB MEDIA' : 'SERVER 4K'}</span>
                    <span class="hero-badge badge-resume">RESUME AT ${formatTime(item.resumeSec)}</span>
                `;
            } else if (item.isLastPlayed) {
                badgesContainer.innerHTML = `
                    <span class="hero-badge badge-accent">★ LAST PLAYED</span>
                    <span class="hero-badge">${item.isUsb ? 'USB MEDIA' : 'SERVER 4K'}</span>
                    <span class="hero-badge">AVPLAY 1080P</span>
                `;
            } else {
                badgesContainer.innerHTML = `
                    <span class="hero-badge badge-accent">★ LATEST DOWNLOAD</span>
                    <span class="hero-badge">${item.isUsb ? 'USB MEDIA' : 'SERVER 4K'}</span>
                    <span class="hero-badge">READY TO STREAM</span>
                `;
            }
        }

        if (hasResume) {
            // Continue Watch as primary, Play from Start as secondary
            if (playBtnIcon) playBtnIcon.textContent = '▶';
            if (playBtnText) playBtnText.textContent = `Continue Watch (${formatTime(item.resumeSec)})`;
            if (secondaryBtnIcon) secondaryBtnIcon.textContent = '↺';
            if (secondaryBtnText) secondaryBtnText.textContent = 'Play from Start';
            if (secondaryBtn) secondaryBtn.style.display = 'inline-flex';
        } else {
            // Play Video as primary, Explore as secondary
            if (playBtnIcon) playBtnIcon.textContent = '▶';
            if (playBtnText) playBtnText.textContent = 'Play Video';
            if (secondaryBtnIcon) secondaryBtnIcon.textContent = '🎬';
            if (secondaryBtnText) secondaryBtnText.textContent = 'All Downloads';
            if (secondaryBtn) secondaryBtn.style.display = 'inline-flex';
        }
    }

    function playSpotlight(restartFromBeginning = false) {
        if (!currentSpotlightItem) determineAndRenderSpotlight();
        if (currentSpotlightItem) {
            launchSpotlightMedia(restartFromBeginning);
        } else if (window.App) {
            window.App.switchView('player', true);
        }
    }

    function launchSpotlightMedia(restartFromBeginning = false) {
        try {
            if (!currentSpotlightItem) {
                if (window.App) window.App.switchView('player', true);
                return;
            }

            const item = currentSpotlightItem;
            const name = item.name || item.cleanTitle || 'Video Stream';
            let streamUrl = resolveStreamUrl(item, name);
            if (!streamUrl) {
                streamUrl = item.streamUrl || item.path || '';
            }

            if (!streamUrl) {
                if (window.FileReceiver && window.FileReceiver.showToast) {
                    window.FileReceiver.showToast('Stream not found — opening Video Player');
                }
                if (window.App) window.App.switchView('player', true);
                return;
            }

            const isDirectStream = !streamUrl.toLowerCase().endsWith('.torrent');
            const isTorrent = !isDirectStream && (name || '').toLowerCase().endsWith('.torrent');

            if (window.FileReceiver && window.FileReceiver.showToast) {
                const actionText = restartFromBeginning ? 'Restarting' : (item.resumeSec > 3 ? 'Continuing' : 'Playing');
                window.FileReceiver.showToast(`${actionText} ${cleanTitle(name)}...`);
            }

            if (item.isDownloading) {
                playActiveDownloadingItem(item, cleanTitle(name), restartFromBeginning ? 0 : (item.resumeSec || 0));
            } else if (isTorrent) {
                if (window.App) window.App.switchView('player');
                const playerModule = window.VideoPlayer || window.Amnis;
                if (playerModule) {
                    playerModule.registerTorrentDownload(name, item.size, streamUrl);
                    playerModule.startTorrentStream(name, item.size, streamUrl);
                }
            } else if (window.Player && window.Player.openMedia) {
                window.Player.openMedia(streamUrl, name, item.subtitleUrl, {
                    restartFromBeginning: restartFromBeginning,
                    resumeTime: restartFromBeginning ? 0 : (item.resumeSec || 0)
                });
            } else if (window.App) {
                window.App.switchView('player', true);
            }
        } catch (err) {
            console.error('[HomeLauncher] launchSpotlightMedia error:', err);
            if (window.FileReceiver && window.FileReceiver.showToast) {
                window.FileReceiver.showToast(`Playback error: ${err.message || err}`);
            }
        }
    }

    function buildMediaPosterCard(item, idx, idPrefix) {
        const card = document.createElement('div');
        card.className = 'media-poster-card focusable';
        card.id = `${idPrefix}-${idx}`;
        card.tabIndex = 0;

        const title = cleanTitle(item.cleanTitle || item.name);
        const isTorrent = (item.name || '').toLowerCase().endsWith('.torrent');
        const sizeStr = item.sizeFormatted || (item.size && window.TVFilesystem ? window.TVFilesystem.formatBytes(item.size) : 'Ready');
        const hasResume = item.resumeSec > 3;
        const progressPercent = (hasResume && item.durationSec > 0) ? Math.min(Math.round((item.resumeSec / item.durationSec) * 100), 98) : 40;

        const gradients = [
            'linear-gradient(135deg, #7b2cbf 0%, #00f2fe 100%)',
            'linear-gradient(135deg, #2563eb 0%, #38bdf8 100%)',
            'linear-gradient(135deg, #059669 0%, #10b981 100%)',
            'linear-gradient(135deg, #d97706 0%, #f59e0b 100%)',
            'linear-gradient(135deg, #9333ea 0%, #ec4899 100%)'
        ];
        const bgGrad = gradients[idx % gradients.length];

        card.innerHTML = `
            <div class="poster-art" style="background:${bgGrad};">
                <span class="poster-play-icon">▶</span>
                <span class="poster-badge">${hasResume ? 'RESUME' : (item.isUsb ? 'USB' : 'SERVER')}</span>
                ${item.isUsb ? '<span class="poster-usb-tag">💾 USB</span>' : ''}
                ${hasResume ? `
                    <div class="poster-progress-track">
                        <div class="poster-progress-fill" style="width: ${progressPercent}%;"></div>
                    </div>
                ` : ''}
            </div>
            <div class="poster-content">
                <div class="poster-title" title="${item.name}">${title}</div>
                <div class="poster-desc">
                    <span>${sizeStr}</span>
                    ${hasResume ? `<span style="color:#00f2fe; font-weight:600;">• ${formatTime(item.resumeSec)}</span>` : ''}
                </div>
            </div>
        `;

        card.addEventListener('click', () => {
            if (window.FileReceiver && window.FileReceiver.showToast) {
                window.FileReceiver.showToast(`Opening ${title}...`);
            }
            if (item.isDownloading) {
                playActiveDownloadingItem(item, title, item.resumeSec || 0);
                return;
            }
            const resolvedUrl = resolveStreamUrl(item, item.name) || item.streamUrl || item.path;
            if (isTorrent) {
                if (window.App) window.App.switchView('player');
                const playerModule = window.VideoPlayer || window.Amnis;
                if (playerModule) {
                    playerModule.registerTorrentDownload(item.name, item.size, resolvedUrl);
                    playerModule.startTorrentStream(item.name, item.size, resolvedUrl);
                }
            } else if (window.Player && window.Player.openMedia) {
                window.Player.openMedia(resolvedUrl, item.name, item.subtitleUrl, {
                    resumeTime: item.resumeSec || 0
                });
            } else if (window.App) {
                window.App.switchView('player', true);
            }
        });

        return card;
    }

    function renderContinueWatching() {
        const continueSection = document.getElementById('continue-watching-section');
        const continueCarousel = document.getElementById('continue-watching-carousel');
        const recentSection = document.getElementById('recent-media-section');
        const recentCarousel = document.getElementById('recent-media-carousel');
        if (!continueCarousel && !recentCarousel) return;

        if (continueCarousel) continueCarousel.innerHTML = '';
        if (recentCarousel) recentCarousel.innerHTML = '';

        const resumeMap = getResumePoints();
        const lastPlayed = getLastPlayedRecord();

        function getResumeForItem(item) {
            if (!item) return null;
            if (resumeMap[item.name]) return resumeMap[item.name];
            if (item.cleanTitle && resumeMap[item.cleanTitle]) return resumeMap[item.cleanTitle];
            const clean = cleanTitle(item.name);
            if (resumeMap[clean]) return resumeMap[clean];

            const lowerName = (item.name || '').toLowerCase();
            const lowerClean = clean.toLowerCase();
            for (const [key, val] of Object.entries(resumeMap)) {
                const kLower = key.toLowerCase();
                const kClean = cleanTitle(key).toLowerCase();
                if (kLower === lowerName || kClean === lowerClean || (lowerClean.length > 2 && kLower.includes(lowerClean)) || (kLower.length > 2 && lowerName.includes(kLower))) {
                    return val;
                }
            }
            return null;
        }

        function getLastPlayedTime(item) {
            if (!lastPlayed) return 0;
            const lpName = (lastPlayed.name || lastPlayed.title || '').toLowerCase();
            const iName = (item.name || '').toLowerCase();
            const iClean = cleanTitle(item.cleanTitle || item.name || '').toLowerCase();
            if (lpName === iName || lpName === iClean || (iClean.length > 2 && lpName.includes(iClean)) || (iClean.length > 2 && iClean.includes(lpName))) {
                return lastPlayed.playedAt || lastPlayed.updatedAt || 0;
            }
            return 0;
        }

        // Separate items with active resume points vs recent/other media
        const resumeItems = [];
        const otherItems = [];
        const matchedResumeKeys = new Set();

        cachedHistory.forEach(item => {
            const rEntry = getResumeForItem(item);
            const rSec = (rEntry && rEntry.time) ? rEntry.time : (typeof rEntry === 'number' ? rEntry : 0);
            const dur = (rEntry && rEntry.duration) ? rEntry.duration : 0;
            const rUpdated = (rEntry && rEntry.updatedAt) ? rEntry.updatedAt : 0;
            const lpTime = getLastPlayedTime(item);
            const recentTimestamp = Math.max(rUpdated, lpTime);

            if (rEntry) {
                Object.entries(resumeMap).forEach(([k, v]) => {
                    if (v === rEntry) matchedResumeKeys.add(k);
                });
            }

            if (rSec > 3) {
                resumeItems.push({
                    ...item,
                    resumeSec: rSec,
                    durationSec: dur,
                    recentTimestamp: recentTimestamp
                });
            } else {
                otherItems.push({
                    ...item,
                    resumeSec: 0,
                    durationSec: 0,
                    recentTimestamp: recentTimestamp
                });
            }
        });

        // Include local resume entries not present in cachedHistory (e.g., USB or direct streams)
        Object.entries(resumeMap).forEach(([key, val]) => {
            if (matchedResumeKeys.has(key)) return;
            if (!val || typeof val !== 'object' || !(val.time > 3) || !val.streamUrl) return;
            resumeItems.push({
                name: key,
                cleanTitle: cleanTitle(key),
                streamUrl: val.streamUrl,
                isUsb: Boolean(val.isUsb) || (typeof val.streamUrl === 'string' && val.streamUrl.startsWith('file://')),
                resumeSec: val.time,
                durationSec: val.duration || 0,
                recentTimestamp: val.updatedAt || 0
            });
        });

        // Sort resume items strictly by most recently watched (descending timestamp)
        resumeItems.sort((a, b) => (b.recentTimestamp || 0) - (a.recentTimestamp || 0));

        // Deduplicate resumeItems by normalized title key (keep most recent / highest resume)
        const dedupedResume = [];
        const seenResumeKeys = new Set();
        resumeItems.forEach(item => {
            const normKey = normalizeTitleKey(item.cleanTitle || item.name) || (item.name || '').toLowerCase();
            if (!normKey || seenResumeKeys.has(normKey)) return;
            seenResumeKeys.add(normKey);
            dedupedResume.push(item);
        });

        // Sort other items so recently watched/completed come first, followed by others
        otherItems.sort((a, b) => (b.recentTimestamp || 0) - (a.recentTimestamp || 0));

        // Deduplicate otherItems and exclude anything already shown in Continue Watching
        const dedupedOther = [];
        const seenOtherKeys = new Set();
        otherItems.forEach(item => {
            const normKey = normalizeTitleKey(item.cleanTitle || item.name) || (item.name || '').toLowerCase();
            if (!normKey || seenResumeKeys.has(normKey) || seenOtherKeys.has(normKey)) return;
            seenOtherKeys.add(normKey);
            dedupedOther.push(item);
        });

        const continueDisplay = dedupedResume.slice(0, 15);
        const recentDisplay = dedupedOther.slice(0, 15);

        if (continueSection) {
            continueSection.style.display = continueDisplay.length > 0 ? '' : 'none';
        }
        if (continueCarousel && continueDisplay.length > 0) {
            continueDisplay.forEach((item, idx) => {
                continueCarousel.appendChild(buildMediaPosterCard(item, idx, 'continue-card'));
            });
        }

        const targetRecentCarousel = recentCarousel || continueCarousel;
        if (!targetRecentCarousel) return;

        if (recentDisplay.length > 0) {
            if (recentSection) recentSection.style.display = '';
            recentDisplay.forEach((item, idx) => {
                targetRecentCarousel.appendChild(buildMediaPosterCard(item, idx, 'recent-card'));
            });
        } else if (continueDisplay.length === 0) {
            if (recentSection) recentSection.style.display = '';
            const starterCards = [
                {
                    title: 'Wireless Phone Transfer',
                    subtitle: 'Send Videos & Media from Mobile',
                    badge: 'FILE RECEIVER',
                    icon: '📱',
                    color: 'linear-gradient(135deg, rgba(123,44,191,0.7) 0%, rgba(0,242,254,0.4) 100%)',
                    action: () => window.App && window.App.switchView('receiver', true)
                },
                {
                    title: 'Stream BitTorrent Media',
                    subtitle: 'AVPlay 4K Hardware Playback',
                    badge: 'VIDEO PLAYER',
                    icon: '🎬',
                    color: 'linear-gradient(135deg, rgba(37,99,235,0.7) 0%, rgba(56,189,248,0.4) 100%)',
                    action: () => window.App && window.App.switchView('player', true)
                },
                {
                    title: 'Browse Connected Drives',
                    subtitle: 'USB Flash Drives & Local Storage',
                    badge: 'STORAGE',
                    icon: '💾',
                    color: 'linear-gradient(135deg, rgba(5,150,105,0.7) 0%, rgba(16,185,129,0.4) 100%)',
                    action: () => window.App && window.App.switchView('filemanager', true)
                }
            ];

            starterCards.forEach((starter, idx) => {
                const card = document.createElement('div');
                card.className = 'media-poster-card focusable';
                card.id = `starter-card-${idx}`;
                card.tabIndex = 0;
                card.innerHTML = `
                    <div class="poster-art" style="background: ${starter.color};">
                        <span class="poster-icon">${starter.icon}</span>
                        <span class="poster-badge">${starter.badge}</span>
                    </div>
                    <div class="poster-content">
                        <div class="poster-title">${starter.title}</div>
                        <div class="poster-desc">${starter.subtitle}</div>
                    </div>
                `;
                card.addEventListener('click', starter.action);
                targetRecentCarousel.appendChild(card);
            });
        } else if (recentSection) {
            recentSection.style.display = 'none';
        }
    }

    function renderStorageHealth() {
        const titleEl = document.getElementById('home-storage-title');
        const descEl = document.getElementById('home-storage-desc');
        const detailsEl = document.getElementById('home-storage-details');

        if (!window.TVFilesystem) return;

        const storages = window.TVFilesystem.getStorages() || [];
        const selected = window.TVFilesystem.getSelectedStorage();
        const pref = window.TVFilesystem.getPreferredStorage ? window.TVFilesystem.getPreferredStorage() : 'usb';
        const usbCount = storages.filter(s => s.isUsb).length;

        if (pref === 'server' || (selected && selected.isServer)) {
            if (titleEl) titleEl.textContent = 'Companion Server (Zero TV Memory)';
            if (descEl) descEl.textContent = 'Save Target: Server Storage /app/uploads/ (Streaming)';
            if (detailsEl) detailsEl.textContent = 'Server Storage Active • Zero TV Space Consumed ✓';
        } else if (titleEl) {
            titleEl.textContent = selected && selected.isUsb ? (selected.displayName || selected.label) : 'Local TV Storage';
            if (descEl) {
                const path = (selected && selected.isUsb) ? `${selected.label}/LinkPlay/Received/` : 'downloads/LinkPlay/Received/';
                descEl.textContent = `Save Target: ${path}`;
            }
            if (detailsEl) {
                detailsEl.textContent = `${usbCount} USB Drive(s) Connected • Storage Active ✓`;
            }
        }
    }

    function renderSystemStatus() {
        const ipEl = document.getElementById('home-tv-ip');
        const serverEl = document.getElementById('home-server-url');

        if (ipEl) {
            ipEl.textContent = (window.FileReceiver && window.FileReceiver.getLocalIP) ? window.FileReceiver.getLocalIP() : '192.168.0.12';
        }
        if (serverEl) {
            serverEl.textContent = window.getServerBaseUrl ? window.getServerBaseUrl() : 'http://192.168.0.14:8080';
        }

        if (window.FileReceiver && window.FileReceiver.renderQRCode) {
            window.FileReceiver.renderQRCode('home-qrcode-container');
        }
    }

    return {
        init: init,
        refresh: refresh,
        applyServerData: applyServerData,
        playSpotlight: playSpotlight,
        determineAndRenderSpotlight: determineAndRenderSpotlight
    };
})();
