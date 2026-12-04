import subprocess
import time
import os
import sys

# Ensure unbuffered console output
sys.stdout.reconfigure(line_buffering=True)

ADB_PATH = r"C:\ADB\adb.exe"
DHU_PATH = r"D:\Android\Sdk\extras\google\auto\desktop-head-unit.exe"
INI_PATH = r"D:\Android\Sdk\extras\google\auto\config\default_720p.ini"

def run_adb(args):
    try:
        res = subprocess.run([ADB_PATH] + args, capture_output=True, text=True, timeout=15)
        return res.stdout.strip()
    except Exception as e:
        return ""

def is_phone_locked():
    out = run_adb(["shell", "dumpsys trust"])
    for line in out.splitlines():
        if "deviceLocked=1" in line:
            return True
    return False

def is_server_listening():
    out = run_adb(["shell", "netstat -tuln"])
    return ":5277" in out

def main():
    print("=" * 70, flush=True)
    print("       ANDROID AUTO DESKTOP HEAD UNIT - LAUNCHER ASSISTANT", flush=True)
    print("=" * 70, flush=True)
    print("", flush=True)

    # 1. Check phone connected
    print("[1/4] Checking phone connection via ADB...", flush=True)
    devices_out = run_adb(["devices"])
    lines = [l for l in devices_out.splitlines() if "\tdevice" in l]
    if not lines:
        print("[ERROR] No connected phone found via ADB!", flush=True)
        print("Please connect your phone via USB and ensure USB debugging is enabled.", flush=True)
        input("\nPress Enter to exit...")
        sys.exit(1)
    
    device_id = lines[0].split("\t")[0]
    print(f"      Phone detected: {device_id}", flush=True)
    print("", flush=True)

    # 2. Check Head Unit Server on phone
    print("[2/4] Checking Android Auto Head Unit Server on phone (port 5277)...", flush=True)
    if is_server_listening():
        print("      [OK] Head Unit Server is already listening on port 5277!", flush=True)
    else:
        print("      Head Unit Server is not running yet.", flush=True)
        
        # Check if phone is locked
        if is_phone_locked():
            print("", flush=True)
            print("*" * 70, flush=True)
            print("  ACTION REQUIRED: YOUR PHONE IS CURRENTLY LOCKED!", flush=True)
            print("  Please UNLOCK your phone screen (Fingerprint or PIN/Pattern).", flush=True)
            print("  Waiting for you to unlock...", flush=True)
            print("*" * 70, flush=True)

            while is_phone_locked():
                time.sleep(1)
            print("  Phone unlocked! Continuing...", flush=True)
            print("", flush=True)

        # Open Android Auto Settings
        print("      Opening Android Auto Settings on phone...", flush=True)
        run_adb(["shell", "cmd statusbar collapse"])
        run_adb(["shell", "input keyevent 224"])
        run_adb(["shell", "am start -a android.intent.action.MAIN -c android.intent.category.DEFAULT -n com.google.android.projection.gearhead/.companion.settings.DefaultSettingsActivity"])
        time.sleep(1.2)

        # Tap 3-dot overflow menu (bounds: [1159, 155] to [1272, 313] -> center: 1215, 234)
        print("      Tapping 3-dot menu...", flush=True)
        run_adb(["shell", "input tap 1215 234"])
        time.sleep(0.8)

        # Tap "Start head unit server" (bounds: [766, 627] to [1227, 695] -> center: 990, 661)
        print("      Tapping 'Start head unit server'...", flush=True)
        run_adb(["shell", "input tap 990 661"])
        time.sleep(1.5)

        # Verify
        if not is_server_listening():
            print("", flush=True)
            print("-" * 70, flush=True)
            print("  NOTICE: If the server did not start automatically:", flush=True)
            print("  1. Look at your phone (Android Auto settings is currently open).", flush=True)
            print("  2. Tap the 3 dots in the top-right corner.", flush=True)
            print("  3. Tap 'Start head unit server'.", flush=True)
            print("  Waiting for server to start...", flush=True)
            print("-" * 70, flush=True)

            for _ in range(25):
                if is_server_listening():
                    break
                time.sleep(1)

        if is_server_listening():
            print("      [SUCCESS] Android Auto Head Unit Server is active on port 5277!", flush=True)
        else:
            print("      [WARNING] Port 5277 not confirmed yet. Proceeding anyway...", flush=True)

    print("", flush=True)

    # 3. Setup ADB port forward
    print("[3/4] Forwarding port 5277 (ADB forward)...", flush=True)
    run_adb(["forward", "tcp:5277", "tcp:5277"])
    print("      Port 5277 forwarded successfully.", flush=True)
    print("", flush=True)

    # 4. Launch DHU
    print("[4/4] Launching Desktop Head Unit (DHU)...", flush=True)
    print("=" * 70, flush=True)
    print(" The car screen window is opening now!", flush=True)
    print(" You can test LinkPlayAuto using your mouse.", flush=True)
    print(" To exit, close the car window or press Ctrl+C here.", flush=True)
    print("=" * 70, flush=True)
    print("", flush=True)

    try:
        subprocess.run([DHU_PATH, "-c", INI_PATH])
    except KeyboardInterrupt:
        print("\nClosed Desktop Head Unit.", flush=True)

if __name__ == "__main__":
    main()
