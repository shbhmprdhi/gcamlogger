#!/usr/bin/env python3
"""USB-only GCamLogger bridge. Python 3 standard library; no root or wireless ADB."""
import argparse
import os
import sys
import hmac
import json
import re
import secrets
import shutil
import subprocess
import threading
import time
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from collections import deque

COMMANDS = {
    "dumpsys media.camera", "lshal", "service list", "cat /proc/cpuinfo",
    "cat /proc/meminfo", "dumpsys thermalservice", "dumpsys media.codec",
    "dumpsys sensorservice", "dumpsys package com.android.camera",
    "ls -lR /vendor/etc/camera /vendor/lib64/camera /vendor/lib/camera /odm/etc/camera /odm/lib64/camera /vendor/lib64/hw /vendor/etc/vintf",
    "getprop ro.product.device; getprop ro.soc.model; getprop ro.board.platform; getprop ro.build.fingerprint; getprop ro.vendor.build.fingerprint; getprop ro.build.version.security_patch",
    "cmd media.camera help", "cmd media.camera watch start -m 3a",
    "cmd media.camera watch dump", "cmd media.camera watch stop",
    "id", "getprop", "dumpsys media.metrics", "dumpsys media.extractor",
    "ls -lR /vendor/etc/camera /odm/etc/camera",
}
LOG = "logcat -d -t 700 -v epoch -s CameraService Camera3-Device CamX CHI QCamera MiuiCamera MediaCodec CCodec AndroidRuntime"
LOG_TAG = re.compile(r"camera|camx|qcamera|\bchi\b|miuicamera|camerahal|codec|androidruntime", re.I)
MAX = 2_000_000

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    base = Path(__file__).resolve().parent
    exe = "adb.exe" if os.name == "nt" else "adb"
    candidates = [base / exe, base / "platform-tools" / exe,
                  base.parent / exe, base.parent / "platform-tools" / exe]
    for name in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(name):
            candidates.append(Path(os.environ[name]) / "platform-tools" / exe)
    local_adb = next((str(p) for p in candidates if p.is_file()), None)
    parser.add_argument("--adb", default=local_adb or shutil.which("adb") or "adb")
    parser.add_argument("--no-adb-restart", action="store_true", help="Do not restart the shared ADB server at launcher startup")
    parser.add_argument("--serial", help="USB device serial (required if multiple)")
    args = parser.parse_args()
    print("GCamLogger USB bridge 0.2.6", flush=True)
    print("[1/5] Checking Python and ADB:", sys.version.split()[0], args.adb, flush=True)
    try:
        version = subprocess.run([args.adb, "version"], capture_output=True, text=True, timeout=10, check=True)
        print(version.stdout.strip(), flush=True)
        if not args.no_adb_restart:
            print("Refreshing ADB server (other ADB sessions may be interrupted)...", flush=True)
            subprocess.run([args.adb, "kill-server"], capture_output=True, timeout=10)
        subprocess.run([args.adb, "start-server"], capture_output=True, timeout=20, check=True)
    except FileNotFoundError:
        raise SystemExit("ADB not found. Put official platform-tools beside this folder, on PATH, or pass --adb with the full executable path.")
    except (subprocess.SubprocessError, OSError) as e:
        raise SystemExit("ADB startup failed: "+str(e))
    print("[2/5] Checking authorized USB device...", flush=True)
    while True:
        listing = subprocess.run([args.adb, "devices", "-l"], capture_output=True, text=True, timeout=20, check=True).stdout
        rows = [line.split() for line in listing.splitlines()[1:] if len(line.split()) >= 2]
        devices = [row[0] for row in rows if row[1]=="device" and ":" not in row[0] and not row[0].startswith("emulator-")]
        if args.serial and args.serial in devices:
            serial=args.serial;break
        if not args.serial and len(devices)==1:
            serial=devices[0];break
        if not args.serial and len(devices)>1:
            print("More than one authorized phone. Disconnect other phones or launch with --serial.", flush=True)
        elif any(row[1]=="unauthorized" for row in rows):
            print("ACTION REQUIRED: unlock phone and accept Allow USB debugging.", flush=True)
        elif any(row[1]=="offline" for row in rows):
            print("Phone offline: reconnect the data cable and unlock the phone.", flush=True)
        else:
            print("Waiting for USB phone. Connect data cable and enable USB debugging.", flush=True)
        time.sleep(3)
    adb = [args.adb, "-s", serial]
    def run(cmd, timeout=20, input_data=None):
        return subprocess.run(adb+cmd, capture_output=True, timeout=timeout, input=input_data)
    identity = run(["shell", "id"]).stdout.decode("utf-8", "replace")
    if "uid=2000(shell)" not in identity and "uid=0(root)" not in identity:
        raise SystemExit("ADB shell identity could not be verified.")
    print("ADB shell identity verified:", identity.strip(), flush=True)
    token = secrets.token_urlsafe(24)
    lock = threading.Lock()
    log_lock = threading.Lock()
    lines = deque(maxlen=10000)
    log_process = None
    dropped = 0
    def start_log():
        nonlocal log_process, dropped
        if log_process is not None and log_process.poll() is None: return
        with log_lock:
            lines.clear()
            dropped = 0
        log_process = subprocess.Popen(adb+["logcat","-T","1","-b","main","-b","system","-b","crash","-v","epoch"],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding="utf-8",errors="replace")
        proc=log_process
        def reader():
            nonlocal dropped
            for line in proc.stdout:
                if LOG_TAG.search(line):
                    with log_lock:
                        if len(lines)==lines.maxlen: dropped+=1
                        lines.append(line[:8192])
        threading.Thread(target=reader,daemon=True).start()
    def drain():
        nonlocal dropped
        with log_lock:
            data = "".join(lines)
            lines.clear()
            if dropped: data = "[DROPPED LOG LINES: %s]\n"%dropped + data
            dropped=0
        if log_process is None or log_process.poll() is not None: data += "\n[LOGCAT NOT RUNNING]"
        return data
    def stop_log():
        nonlocal log_process
        if log_process is not None:
            log_process.terminate()
            try: log_process.wait(timeout=3)
            except subprocess.TimeoutExpired: log_process.kill()
            log_process=None
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*args): pass
        def reply(self,code,body):
            data=json.dumps(body,ensure_ascii=False).encode("utf-8")
            self.send_response(code);self.send_header("Content-Type","application/json");self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)
        def do_POST(self):
            if self.path!="/v1/collect" or not hmac.compare_digest(self.headers.get("Authorization",""),"Bearer "+token):
                self.reply(403,{"error":"Invalid bridge authorization"});return
            try:
                size=int(self.headers.get("Content-Length","0"))
                if not 0<size<=8192: raise ValueError("Invalid request size")
                request=json.loads(self.rfile.read(size))
                cmd=request["command"]
                limit=max(1024,min(int(request.get("maxBytes",MAX)),MAX))
                seconds=max(1,min(int(request.get("seconds",20)),45))
                if cmd not in COMMANDS and cmd!=LOG and cmd not in ("bridge log start","bridge log stop"):
                    self.reply(400,{"error":"Command not allowlisted"});return
                with lock:
                    if cmd=="bridge log start": start_log();output="Continuous host logcat started"
                    elif cmd=="bridge log stop": output=drain();stop_log()
                    elif cmd==LOG: output=drain()
                    else:
                        r=run(["shell",cmd],seconds)
                        output=(r.stdout+r.stderr).decode("utf-8","replace")
                        if r.returncode: output+="\n[EXIT CODE %d]"%r.returncode
                encoded=output.encode("utf-8")
                if len(encoded)>limit: output=encoded[:limit].decode("utf-8","ignore")+"\n[OUTPUT LIMIT]"
                self.reply(200,{"output":output})
            except subprocess.TimeoutExpired as e:
                data=(e.stdout or b"")+(e.stderr or b"")
                self.reply(200,{"output":data[:MAX].decode("utf-8","replace")+"\n[TIMEOUT: PARTIAL OUTPUT]"})
            except (ValueError,KeyError,TypeError,UnicodeError) as e: self.reply(400,{"error":str(e)})
            except Exception as e: self.reply(503,{"error":str(e)})
    server=ThreadingHTTPServer(("127.0.0.1",0),Handler)
    port=server.server_address[1]
    print("[3/5] Establishing USB reverse tunnel...", flush=True)
    reverse=run(["reverse","tcp:38491","tcp:"+str(port)])
    if reverse.returncode: server.server_close();raise SystemExit("ADB reverse failed: "+reverse.stderr.decode("utf-8","replace"))
    # Start accepting requests before the phone verifies its credential.
    worker = threading.Thread(target=server.serve_forever, daemon=True)
    worker.start()
    try:
        current = run(["shell", "am get-current-user"], 10).stdout.decode("utf-8", "replace").strip()
        if not current.isdecimal(): raise SystemExit("Cannot identify the current Android user.")
        package = "io.github.shbhmprdhi.gcamlogger"
        installed = run(["shell", "pm", "path", "--user", current, package], 10)
        if installed.returncode or b"package:" not in installed.stdout:
            raise SystemExit("GCamLogger is not installed for the current Android user "+current+". Install the matching APK first.")
        print("[4/5] Provisioning GCamLogger for Android user "+current+"...", flush=True)
        # Secret goes over ADB stdin, not host argv, terminal output, or an Activity intent.
        # The provider requires android.permission.DUMP and verifies the Binder caller UID.
        command = ('IFS= read -r TOKEN; content call --user '+current+
                   ' --uri content://'+package+'.usb-provision --method provision --arg "$TOKEN"')
        print("Activating GCamLogger automatically...", flush=True)
        provision = run(["shell", "-T", command], 30, (token+"\n").encode("ascii"))
        reply = provision.stdout.decode("utf-8", "replace")
        details = (provision.stdout + provision.stderr).decode("utf-8", "replace").replace(token, "[REDACTED]").strip()
        if provision.returncode or not re.search(r"\bstatus=connected(?:[},\s]|$)", reply):
            if "status=recording_active" in reply:
                raise SystemExit("Stop the active GCamLogger recording and run the launcher again.")
            print("Provisioning response:", details[:2000] or "(no output)", flush=True)
            raise SystemExit("Automatic activation failed. Confirm the matching APK, USB authorization and phone unlock. If it still fails, share the messages above (no token needed).")
        print("[5/5] Shell access verified; opening app...", flush=True)
        launched = run(["shell", "am", "start", "--user", current, "-n", package+"/.MainActivity"], 15)
        if launched.returncode or b"Error:" in launched.stdout+launched.stderr:
            print("USB verified. Open GCamLogger manually.", flush=True)
        else:
            print("USB verified. GCamLogger is ready.", flush=True)
        print("Keep USB connected and this window open. Ctrl+C stops the bridge.", flush=True)
        while worker.is_alive(): worker.join(1)
    except KeyboardInterrupt: pass
    finally:
        server.shutdown()
        stop_log()
        server.server_close()
        try: run(["shell","cmd media.camera watch stop"],5)
        except Exception: pass
        try: run(["reverse","--remove","tcp:38491"],5)
        except Exception: pass

if __name__=="__main__": main()
