import os
import time
from playwright.sync_api import sync_playwright

def capture():
    script_dir = os.path.dirname(os.path.abspath(__file__))
    root_dir = os.path.dirname(script_dir)
    app_html = os.path.join(root_dir, 'app', 'index.html').replace('\\', '/')
    sender_html = os.path.join(root_dir, 'server', 'public', 'sender.html').replace('\\', '/')
    output_dir = os.path.join(root_dir, 'docs', 'images')
    os.makedirs(output_dir, exist_ok=True)

    with sync_playwright() as p:
        browser = p.chromium.launch()

        # -------------------------------------------------------------
        # 1. 01_home_launcher.png (1920x1080)
        # -------------------------------------------------------------
        page = browser.new_page(viewport={'width': 1920, 'height': 1080})
        page.goto(f'file:///{app_html}')
        page.wait_for_timeout(500)

        # Inject realistic home cards and ensure LinkPlay branding
        page.evaluate("""() => {
            // Set brand title
            const brandTitle = document.querySelector('.brand-title');
            if (brandTitle) brandTitle.textContent = 'LINKPLAY';

            // Ensure hero banner
            const heroTitle = document.getElementById('hero-title');
            if (heroTitle) heroTitle.textContent = 'LinkPlay';

            // Populate Continue Watching
            const cwList = document.getElementById('home-cw-list');
            if (cwList) {
                cwList.innerHTML = `
                    <div class="media-card focusable active" style="min-width:320px; background:rgba(22, 16, 34, 0.9); border-radius:16px; border:2px solid #00f2fe; overflow:hidden; padding:12px; box-shadow: 0 0 20px rgba(0,242,254,0.3);">
                        <div style="height:170px; background:linear-gradient(135deg, #1e1b4b, #312e81); border-radius:10px; display:flex; align-items:center; justify-content:center; font-size:52px; position:relative;">
                            🎬
                            <span style="position:absolute; bottom:8px; right:8px; background:rgba(0,0,0,0.7); padding:2px 8px; border-radius:4px; font-size:12px; color:#00f2fe; font-weight:700;">4K HDR</span>
                        </div>
                        <div style="margin-top:10px; font-weight:700; font-size:17px; color:#fff;">Dune: Part Two (2024)</div>
                        <div style="font-size:12px; color:#94a3b8; margin-top:2px;">Resume at 1h 14m • 4K AVPlay</div>
                        <div style="height:4px; width:100%; background:rgba(255,255,255,0.1); border-radius:2px; margin-top:8px; overflow:hidden;">
                            <div style="height:100%; width:45%; background:#00f2fe;"></div>
                        </div>
                    </div>
                    <div class="media-card focusable" style="min-width:320px; background:rgba(22, 16, 34, 0.7); border-radius:16px; border:1px solid rgba(255,255,255,0.1); overflow:hidden; padding:12px;">
                        <div style="height:170px; background:linear-gradient(135deg, #0f172a, #1e293b); border-radius:10px; display:flex; align-items:center; justify-content:center; font-size:52px;">
                            🌌
                        </div>
                        <div style="margin-top:10px; font-weight:700; font-size:17px; color:#fff;">Avatar: The Way of Water</div>
                        <div style="font-size:12px; color:#94a3b8; margin-top:2px;">Resume at 48m • 1080p 60fps</div>
                        <div style="height:4px; width:100%; background:rgba(255,255,255,0.1); border-radius:2px; margin-top:8px; overflow:hidden;">
                            <div style="height:100%; width:28%; background:#a855f7;"></div>
                        </div>
                    </div>
                    <div class="media-card focusable" style="min-width:320px; background:rgba(22, 16, 34, 0.7); border-radius:16px; border:1px solid rgba(255,255,255,0.1); overflow:hidden; padding:12px;">
                        <div style="height:170px; background:linear-gradient(135deg, #2e1065, #4c1d95); border-radius:10px; display:flex; align-items:center; justify-content:center; font-size:52px;">
                            🚀
                        </div>
                        <div style="margin-top:10px; font-weight:700; font-size:17px; color:#fff;">Interstellar (2014) IMAX</div>
                        <div style="font-size:12px; color:#94a3b8; margin-top:2px;">Watched • Completed</div>
                        <div style="height:4px; width:100%; background:rgba(255,255,255,0.1); border-radius:2px; margin-top:8px; overflow:hidden;">
                            <div style="height:100%; width:100%; background:#10b981;"></div>
                        </div>
                    </div>
                `;
            }

            // Set companion server widget info
            const storageDesc = document.getElementById('home-storage-desc');
            if (storageDesc) storageDesc.textContent = 'Save Target: /LinkPlay/Received/';
            const storageDetails = document.getElementById('home-storage-details');
            if (storageDetails) storageDetails.textContent = 'USB Drive Active (38.2 GB Free) ✓';
        }""")
        page.wait_for_timeout(300)
        page.screenshot(path=os.path.join(output_dir, '01_home_launcher.png'))
        print("Captured 01_home_launcher.png")

        # -------------------------------------------------------------
        # 2. 02_video_player.png (1920x1080)
        # -------------------------------------------------------------
        page.evaluate("""() => {
            document.querySelectorAll('.app-view').forEach(v => v.classList.remove('active-view'));
            document.querySelectorAll('.nav-tab').forEach(t => t.classList.remove('active'));
            document.getElementById('view-player').classList.add('active-view');
            document.getElementById('tab-player').classList.add('active');

            const dlList = document.getElementById('player-downloads-list');
            if (dlList) {
                dlList.innerHTML = `
                    <div style="background:rgba(22, 16, 34, 0.95); border:2px solid #00f2fe; border-radius:16px; padding:24px; margin-bottom:16px; box-shadow:0 0 25px rgba(0,242,254,0.25);">
                        <div style="display:flex; justify-content:space-between; align-items:center;">
                            <div style="font-size:24px; font-weight:800; color:#fff;">⚡ Dune.Part.Two.2024.2160p.UHD.HDR.mkv</div>
                            <span style="background:rgba(0,242,254,0.15); color:#00f2fe; padding:4px 12px; border-radius:6px; font-weight:700; font-size:14px; border:1px solid #00f2fe;">STREAMING LIVE (4K AVPlay)</span>
                        </div>
                        <div style="display:flex; gap:24px; margin-top:16px; color:#94a3b8; font-size:14px;">
                            <span>🌐 Peers: <strong style="color:#fff;">48 active</strong></span>
                            <span>⚡ Speed: <strong style="color:#00f2fe;">22.4 MB/s</strong></span>
                            <span>📦 Verified Pieces: <strong style="color:#10b981;">68% (Sequential)</strong></span>
                            <span>⏱️ Remaining: <strong style="color:#fff;">3m 40s</strong></span>
                        </div>
                        <div style="height:8px; width:100%; background:rgba(255,255,255,0.1); border-radius:4px; margin-top:14px; overflow:hidden;">
                            <div style="height:100%; width:68%; background:linear-gradient(90deg, #7b2cbf, #00f2fe);"></div>
                        </div>
                        <div style="display:flex; gap:12px; margin-top:16px;">
                            <button class="hero-btn-primary" style="padding:10px 24px; font-size:15px;">▶ Play / Resume</button>
                            <button class="hero-btn-secondary" style="padding:10px 24px; font-size:15px;">📑 Select Episode</button>
                            <button class="hero-btn-secondary" style="padding:10px 24px; font-size:15px;">⏸ Pause</button>
                            <button class="hero-btn-secondary" style="padding:10px 24px; font-size:15px; color:#00f2fe;">⚡ Priority: Highest</button>
                        </div>
                    </div>
                    <div style="background:rgba(22, 16, 34, 0.75); border:1px solid rgba(255,255,255,0.1); border-radius:16px; padding:20px;">
                        <div style="display:flex; justify-content:space-between; align-items:center;">
                            <div style="font-size:20px; font-weight:700; color:#fff;">📥 Oppenheimer.2023.IMAX.1080p.mkv</div>
                            <span style="background:rgba(16,185,129,0.15); color:#10b981; padding:4px 12px; border-radius:6px; font-weight:700; font-size:13px; border:1px solid #10b981;">100% COMPLETED</span>
                        </div>
                        <div style="display:flex; gap:24px; margin-top:10px; color:#94a3b8; font-size:13px;">
                            <span>Size: 8.42 GB</span>
                            <span>Destination: /LinkPlay/Received/</span>
                            <span>Ready to Play</span>
                        </div>
                    </div>
                `;
            }
        }""")
        page.wait_for_timeout(300)
        page.screenshot(path=os.path.join(output_dir, '02_video_player.png'))
        print("Captured 02_video_player.png")

        # -------------------------------------------------------------
        # 3. 03_file_receiver.png (1920x1080)
        # -------------------------------------------------------------
        page.evaluate("""() => {
            document.querySelectorAll('.app-view').forEach(v => v.classList.remove('active-view'));
            document.querySelectorAll('.nav-tab').forEach(t => t.classList.remove('active'));
            document.getElementById('view-receiver').classList.add('active-view');
            document.getElementById('tab-receiver').classList.add('active');

            const queue = document.getElementById('receiver-transfer-queue');
            if (queue) {
                queue.innerHTML = `
                    <div style="background:rgba(22,16,34,0.9); border:1px solid #10b981; border-radius:14px; padding:18px; margin-bottom:12px;">
                        <div style="display:flex; justify-content:space-between; align-items:center;">
                            <span style="font-size:17px; font-weight:700; color:#fff;">✓ Oppenheimer.2023.IMAX.1080p.mkv</span>
                            <span style="color:#10b981; font-weight:700; font-size:14px;">100% COMPLETED</span>
                        </div>
                        <div style="height:6px; width:100%; background:rgba(255,255,255,0.1); border-radius:3px; margin:10px 0; overflow:hidden;">
                            <div style="height:100%; width:100%; background:linear-gradient(90deg, #10b981, #00f2fe);"></div>
                        </div>
                        <div style="display:flex; justify-content:space-between; font-size:13px; color:#94a3b8;">
                            <span>Saved to USB Drive: <strong style="color:#fff;">removable_sda1/LinkPlay/Received/</strong></span>
                            <span style="color:#00f2fe; font-weight:700;">8.42 GB</span>
                        </div>
                    </div>
                `;
            }
        }""")
        page.wait_for_timeout(300)
        page.screenshot(path=os.path.join(output_dir, '03_file_receiver.png'))
        print("Captured 03_file_receiver.png")

        # -------------------------------------------------------------
        # 4. 04_file_manager.png (1920x1080)
        # -------------------------------------------------------------
        page.evaluate("""() => {
            document.querySelectorAll('.app-view').forEach(v => v.classList.remove('active-view'));
            document.querySelectorAll('.nav-tab').forEach(t => t.classList.remove('active'));
            document.getElementById('view-filemanager').classList.add('active-view');
            document.getElementById('tab-filemanager').classList.add('active');

            const pills = document.getElementById('fm-storage-pills');
            if (pills) {
                pills.innerHTML = `
                    <button class="settings-pill focusable active" style="padding:10px 20px; font-size:15px; border-color:#00f2fe; background:rgba(0,242,254,0.15); color:#fff;">
                        <span>💾</span><span>USB 1: SanDisk Ultra (38.2 GB Free)</span>
                    </button>
                    <button class="settings-pill focusable" style="padding:10px 20px; font-size:15px;">
                        <span>📱</span><span>Internal Flash (4.2 GB Free)</span>
                    </button>
                    <button class="settings-pill focusable" style="padding:10px 20px; font-size:15px;">
                        <span>🖥️</span><span>Server Storage (240 GB Free)</span>
                    </button>
                `;
            }

            const grid = document.getElementById('fm-file-grid');
            if (grid) {
                grid.innerHTML = `
                    <div class="file-card focusable" style="display:flex; flex-direction:column; align-items:center; justify-content:center; padding:28px 16px; background:rgba(22,16,34,0.8); border-radius:16px; border:1px solid rgba(255,255,255,0.12);">
                        <div style="font-size:52px; margin-bottom:10px;">📁</div>
                        <div style="font-size:17px; font-weight:700; color:#fff; text-align:center;">Movies &amp; Series</div>
                        <div style="font-size:13px; color:#94a3b8; margin-top:4px;">18 items • LinkPlay</div>
                    </div>
                    <div class="file-card focusable active" style="display:flex; flex-direction:column; align-items:center; justify-content:center; padding:28px 16px; background:rgba(22,16,34,0.9); border-radius:16px; border:2px solid #00f2fe; box-shadow:0 0 20px rgba(0,242,254,0.25);">
                        <div style="font-size:52px; margin-bottom:10px;">🎬</div>
                        <div style="font-size:17px; font-weight:700; color:#fff; text-align:center;">Dune.Part.Two.2024.mkv</div>
                        <div style="font-size:13px; color:#00f2fe; margin-top:4px;">Video • 6.45 GB</div>
                    </div>
                    <div class="file-card focusable" style="display:flex; flex-direction:column; align-items:center; justify-content:center; padding:28px 16px; background:rgba(22,16,34,0.8); border-radius:16px; border:1px solid rgba(255,255,255,0.12);">
                        <div style="font-size:52px; margin-bottom:10px;">🧲</div>
                        <div style="font-size:17px; font-weight:700; color:#fff; text-align:center;">Oppenheimer.2023.torrent</div>
                        <div style="font-size:13px; color:#10b981; margin-top:4px;">BitTorrent • 88 KB</div>
                    </div>
                    <div class="file-card focusable" style="display:flex; flex-direction:column; align-items:center; justify-content:center; padding:28px 16px; background:rgba(22,16,34,0.8); border-radius:16px; border:1px solid rgba(255,255,255,0.12);">
                        <div style="font-size:52px; margin-bottom:10px;">🎵</div>
                        <div style="font-size:17px; font-weight:700; color:#fff; text-align:center;">Hans_Zimmer_Live.flac</div>
                        <div style="font-size:13px; color:#94a3b8; margin-top:4px;">Audio • 380 MB</div>
                    </div>
                `;
            }
        }""")
        page.wait_for_timeout(300)
        page.screenshot(path=os.path.join(output_dir, '04_file_manager.png'))
        print("Captured 04_file_manager.png")

        # -------------------------------------------------------------
        # 5. 05_tv_booster_modal.png (1920x1080)
        # -------------------------------------------------------------
        page.evaluate("""() => {
            // Show Home View in background
            document.querySelectorAll('.app-view').forEach(v => v.classList.remove('active-view'));
            document.querySelectorAll('.nav-tab').forEach(t => t.classList.remove('active'));
            document.getElementById('view-home').classList.add('active-view');
            document.getElementById('tab-home').classList.add('active');

            // Inject TV Performance Booster & AdBlocker Guide dialog
            let boosterModal = document.getElementById('booster-modal-injected');
            if (!boosterModal) {
                boosterModal = document.createElement('div');
                boosterModal.id = 'booster-modal-injected';
                boosterModal.className = 'app-dialog-backdrop dialog-open';
                boosterModal.style.display = 'flex';
                boosterModal.style.zIndex = '9999';
                boosterModal.innerHTML = `
                    <div class="dialog-window" style="width: 820px; background: #161022; border: 2px solid #00f2fe; border-radius: 24px; padding: 40px; box-shadow: 0 0 50px rgba(0,242,254,0.3);">
                        <div class="dialog-title" style="font-size: 28px; font-weight: 800; color: #fff; display: flex; align-items: center; gap: 12px;">
                            <span>🛡️</span><span>LinkPlay TV Performance Booster &amp; AdBlock</span>
                        </div>
                        <div class="dialog-body" style="font-size: 16px; color: #94a3b8; line-height: 1.6; margin-top: 16px;">
                            <div style="background: rgba(0,242,254,0.08); border-left: 4px solid #00f2fe; padding: 14px 18px; border-radius: 8px; margin-bottom: 20px;">
                                <strong style="color: #fff; font-size: 17px;">🚀 Samsung Tizen Optimization Suite:</strong><br>
                                Stop Smart Hub startup lag, block telemetry tracking, and purge background memory.
                            </div>
                            <div style="display: flex; flex-direction: column; gap: 14px;">
                                <div style="display: flex; align-items: center; justify-content: space-between; background: rgba(255,255,255,0.04); padding: 12px 18px; border-radius: 12px;">
                                    <span>🧹 <strong>RAM Memory Purge:</strong> Clear background apps and WebKit cache</span>
                                    <span style="color: #10b981; font-weight: 700;">Cleaned (420 MB Freed) ✓</span>
                                </div>
                                <div style="display: flex; align-items: center; justify-content: space-between; background: rgba(255,255,255,0.04); padding: 12px 18px; border-radius: 12px;">
                                    <span>🛡️ <strong>AdGuard Private DNS:</strong> Block ads across Tizen apps (<code>dns.adguard.com</code>)</span>
                                    <span style="color: #00f2fe; font-weight: 700;">Active ✓</span>
                                </div>
                                <div style="display: flex; align-items: center; justify-content: space-between; background: rgba(255,255,255,0.04); padding: 12px 18px; border-radius: 12px;">
                                    <span>⚡ <strong>Hardware Acceleration:</strong> Samsung AVPlay direct hardware video pipeline</span>
                                    <span style="color: #10b981; font-weight: 700;">Enabled (4K 60fps) ✓</span>
                                </div>
                            </div>
                        </div>
                        <div class="dialog-actions" style="margin-top: 24px; display: flex; justify-content: flex-end; gap: 14px;">
                            <button class="hero-btn-primary" style="padding: 12px 28px; font-size: 16px;">🚀 Boost TV Performance Now</button>
                            <button class="hero-btn-secondary" style="padding: 12px 24px; font-size: 16px;">Close</button>
                        </div>
                    </div>
                `;
                document.body.appendChild(boosterModal);
            }
        }""")
        page.wait_for_timeout(300)
        page.screenshot(path=os.path.join(output_dir, '05_tv_booster_modal.png'))
        print("Captured 05_tv_booster_modal.png")
        page.close()

        # -------------------------------------------------------------
        # 6. 06_mobile_sender_web.png (1200x800)
        # -------------------------------------------------------------
        sender_page = browser.new_page(viewport={'width': 1200, 'height': 800})
        sender_page.goto(f'file:///{sender_html}')
        sender_page.wait_for_timeout(500)
        sender_page.screenshot(path=os.path.join(output_dir, '06_mobile_sender_web.png'))
        print("Captured 06_mobile_sender_web.png")
        sender_page.close()

        browser.close()
    print("ALL 6 SHOWCASE SCREENSHOTS GENERATED SUCCESSFULLY!")

if __name__ == '__main__':
    capture()
