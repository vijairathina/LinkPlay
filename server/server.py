#!/usr/bin/env python3
"""
Samsung Tizen TV File Hub - Companion HTTP & Transfer Bridge Server
Lightweight, zero-dependency server that hosts the Web Sender UI,
receives files from phones/PCs, and streams them directly to the Samsung TV app
over WebSockets (RFC 6455) and Server-Sent Events (SSE).
"""

import os
import sys
import json
import time
import uuid
import cgi
import struct
import base64
import hashlib
import threading
import subprocess
import re
import shutil
import urllib.parse
from http.server import HTTPServer, BaseHTTPRequestHandler
from socketserver import ThreadingMixIn

PORT = int(os.environ.get("PORT", 8080))
TORRENT_STREAM_PORT = int(os.environ.get("TORRENT_STREAM_PORT", 8889))
HOST_IP = os.environ.get("HOST_IP", "192.168.0.14")
BIND_IP = os.environ.get("BIND_IP", "0.0.0.0")
BASE_DIR = os.path.dirname(os.path.abspath(__file__))
PUBLIC_DIR = os.path.join(BASE_DIR, 'public')
UPLOADS_DIR = os.path.join(BASE_DIR, 'uploads')
DOWNLOADS_DIR = os.path.join(BASE_DIR, 'downloads')
THUMBNAILS_DIR = os.path.join(BASE_DIR, 'thumbnails')

os.makedirs(UPLOADS_DIR, exist_ok=True)
os.makedirs(PUBLIC_DIR, exist_ok=True)
os.makedirs(DOWNLOADS_DIR, exist_ok=True)
os.makedirs(THUMBNAILS_DIR, exist_ok=True)

CURRENT_STORAGE_TARGET = "Server Storage"
MEDIA_TRACKS_CACHE = {}


def format_bytes(bytes_num):
    if not bytes_num or bytes_num <= 0:
        return "0 B"
    for unit in ['B', 'KB', 'MB', 'GB', 'TB']:
        if bytes_num < 1024.0:
            return f"{bytes_num:.2f} {unit}"
        bytes_num /= 1024.0
    return f"{bytes_num:.2f} PB"

def get_mime_type(filepath):
    ext = filepath.lower().split('.')[-1]
    if ext in ('mp4', 'm4v'): return 'video/mp4'
    elif ext == 'mkv': return 'video/x-matroska'
    elif ext == 'webm': return 'video/webm'
    elif ext == 'avi': return 'video/x-msvideo'
    elif ext == 'mov': return 'video/quicktime'
    elif ext == 'ts': return 'video/mp2t'
    elif ext == 'mp3': return 'audio/mpeg'
    elif ext == 'aac': return 'audio/aac'
    elif ext == 'flac': return 'audio/flac'
    elif ext in ('srt', 'vtt'): return 'text/plain; charset=utf-8'
    elif ext == 'torrent': return 'application/x-bittorrent'
    return 'application/octet-stream'

def ensure_mkv_cues(filepath):
    """Ensures an MKV file contains a valid Cues index table for Samsung TV AVPlay seeking."""
    if not filepath or not os.path.exists(filepath) or not filepath.lower().endswith('.mkv'):
        return False
    try:
        size = os.path.getsize(filepath)
        if size < 1024 * 1024:
            return False
        with open(filepath, 'rb') as f:
            f.seek(max(0, size - 500000))
            tail = f.read()
            if b'\x1c\x53\xbb\x6b' in tail:
                return True

        mkvmerge_bin = shutil.which('mkvmerge')
        if not mkvmerge_bin:
            return False

        print(f"[MKV Cues] Repairing missing seek table in '{os.path.basename(filepath)}' using mkvmerge...")
        tmp_fixed = filepath + '.cues_fix.mkv'
        res = subprocess.run([mkvmerge_bin, '-o', tmp_fixed, filepath],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=120)
        if res.returncode in (0, 1) and os.path.exists(tmp_fixed):
            os.replace(tmp_fixed, filepath)
            print(f"[MKV Cues] Successfully rebuilt seek table for '{os.path.basename(filepath)}'")
            return True
        elif os.path.exists(tmp_fixed):
            try: os.remove(tmp_fixed)
            except Exception: pass
    except Exception as e:
        print(f"[MKV Cues] Error checking/fixing cues in '{filepath}': {e}")
    return False

def find_media_file(filename_or_query):
    """Finds an exact uploaded or downloaded file on disk."""
    if not filename_or_query:
        return None
    
    clean_target = os.path.basename(filename_or_query).strip()

    # 1. Exact match in UPLOADS_DIR (for uploaded files, torrents, etc.)
    p = os.path.join(UPLOADS_DIR, clean_target)
    if os.path.exists(p) and os.path.isfile(p):
        return p

    # 2. Exact match in DOWNLOADS_DIR (for downloaded videos, files, etc.)
    p = os.path.join(DOWNLOADS_DIR, clean_target)
    if os.path.exists(p) and os.path.isfile(p):
        return p

    # 3. Case-insensitive or clean match in UPLOADS_DIR
    target_lower = clean_target.lower()
    for root, dirs, files in os.walk(UPLOADS_DIR):
        for f in files:
            if f.lower() == target_lower:
                return os.path.join(root, f)

    # 4. Case-insensitive or clean match in DOWNLOADS_DIR
    for root, dirs, files in os.walk(DOWNLOADS_DIR):
        for f in files:
            if f.lower() == target_lower:
                return os.path.join(root, f)

    # 5. Substring match in DOWNLOADS_DIR
    for root, dirs, files in os.walk(DOWNLOADS_DIR):
        for f in files:
            if target_lower in f.lower() or f.lower() in target_lower:
                return os.path.join(root, f)

    # 6. Directory / token match in DOWNLOADS_DIR (e.g. multi-episode torrent bundle name -> first video inside)
    video_exts = ('.mkv', '.mp4', '.avi', '.mov', '.webm', '.ts')
    stem = re.sub(r'\.(torrent|mkv|mp4|avi|mov|webm|ts)$', '', target_lower).strip()
    stem = re.sub(r'^www\.[a-z0-9.\-_]+\s*-\s*', '', stem)
    tokens = [t for t in re.split(r'[^a-z0-9]+', stem) if len(t) >= 3 and t not in ('true', 'web', 'webdl', 'hdrip', 'hevc', 'avc', 'aac', 'esub', '1080p', '720p', '480p')]
    if tokens:
        key_tokens = tokens[:3]
        best_match = None
        best_size = -1
        for root, dirs, files in os.walk(DOWNLOADS_DIR):
            for f in files:
                if not f.lower().endswith(video_exts):
                    continue
                full_p = os.path.join(root, f)
                rel_lower = os.path.relpath(full_p, DOWNLOADS_DIR).lower()
                if all(tok in rel_lower for tok in key_tokens):
                    try:
                        sz = os.path.getsize(full_p)
                    except Exception:
                        sz = 0
                    if sz > best_size:
                        best_size = sz
                        best_match = full_p
        if best_match:
            return best_match

    return None

def find_torrent_file(filename_or_query):
    """Finds exact, prefix, or keyword-matched torrent file in UPLOADS_DIR. Never returns an unrelated movie."""
    if not filename_or_query:
        return None

    clean = os.path.basename(filename_or_query).strip()
    p = os.path.join(UPLOADS_DIR, clean)
    if os.path.exists(p) and os.path.isfile(p):
        return p

    stem = re.sub(r'\.torrent$', '', clean, flags=re.IGNORECASE).strip()
    target_lower = clean.lower()
    stem_lower = stem.lower()

    torrents = [f for f in os.listdir(UPLOADS_DIR) if f.lower().endswith('.torrent')]

    # 1. Exact case-insensitive match
    for f in torrents:
        if f.lower() == target_lower or f.lower() == stem_lower + '.torrent':
            return os.path.join(UPLOADS_DIR, f)

    # 2. Prefix / substring match (handles truncated filenames)
    for f in torrents:
        f_stem = re.sub(r'\.torrent$', '', f, flags=re.IGNORECASE).lower()
        if (len(stem_lower) >= 20 and (stem_lower.startswith(f_stem[:30]) or f_stem.startswith(stem_lower[:30]))) or \
           (stem_lower in f_stem or f_stem in stem_lower):
            return os.path.join(UPLOADS_DIR, f)

    # 3. Release title and year keyword match, e.g. "Title (Year)"
    m = re.search(r'-\s*([A-Za-z0-9\s]+?)\s*\((\d{4})\)', clean)
    if m:
        keyword = m.group(1).strip().lower()
        year = m.group(2)
        for f in torrents:
            if keyword in f.lower() and year in f:
                return os.path.join(UPLOADS_DIR, f)

    # 4. Fallback search by any distinct release title word
    words = [w for w in re.split(r'[^a-zA-Z0-9]+', stem_lower) if len(w) >= 3 and w not in (
        'tamil', 'hindi', 'telugu', '1080p', '720p', 'hevc', 'x264', 'x265', 'true',
        'web', 'dl', 'hdts', 'hdrip', 'atmos', 'esub', 'clean', 'www', 'torrent', 'bluray', 'remux', 'dvdrip', 'aac', 'ac3')]
    if words:
        for f in torrents:
            f_lower = f.lower()
            if all(w in f_lower for w in words):
                return os.path.join(UPLOADS_DIR, f)

    return None

def get_torrent_main_file_info(torrent_path):
    """Extracts target video file name and expected size in bytes from torrent file metadata."""
    if not torrent_path or not os.path.exists(torrent_path):
        return None, 0
    try:
        with open(torrent_path, 'rb') as f:
            c = f.read()
        names = re.findall(rb'4:name(\d+):', c)
        file_name = None
        if names:
            n_len = int(names[0])
            idx = c.find(b'4:name' + str(n_len).encode() + b':') + len(b'4:name' + str(n_len).encode() + b':')
            file_name = c[idx:idx+n_len].decode('utf-8', errors='ignore')
        lengths = re.findall(rb'6:lengthi(\d+)e', c)
        if not lengths:
            lengths = re.findall(rb':lengthi(\d+)e', c)
        tot_size = max(int(l) for l in lengths) if lengths else 0
        return file_name, tot_size
    except Exception:
        return None, 0

def parse_torrent_files(torrent_path):
    """Parses .torrent bencode metadata and returns list of video files/episodes."""
    if not torrent_path or not os.path.exists(torrent_path):
        return []

    try:
        with open(torrent_path, 'rb') as f:
            data = f.read()

        def decode_bencode(idx=0):
            if idx >= len(data): return None, idx
            b = data[idx:idx+1]
            if b == b'i':
                end = data.find(b'e', idx)
                return int(data[idx+1:end]), end + 1
            elif b == b'l':
                idx += 1
                res = []
                while idx < len(data) and data[idx:idx+1] != b'e':
                    val, idx = decode_bencode(idx)
                    res.append(val)
                return res, idx + 1
            elif b == b'd':
                idx += 1
                res = {}
                while idx < len(data) and data[idx:idx+1] != b'e':
                    key, idx = decode_bencode(idx)
                    val, idx = decode_bencode(idx)
                    if isinstance(key, bytes):
                        try: key = key.decode('utf-8', errors='ignore')
                        except Exception: key = str(key)
                    res[key] = val
                return res, idx + 1
            elif b.isdigit():
                colon = data.find(b':', idx)
                length = int(data[idx:colon])
                start = colon + 1
                return data[start:start+length], start + length
            return None, idx + 1

        meta, _ = decode_bencode(0)
        info = meta.get('info', {}) if meta else {}
        files_list = []
        video_exts = ('.mkv', '.mp4', '.avi', '.mov', '.webm', '.ts')
        import urllib.parse

        if 'files' in info:
            for idx, item in enumerate(info['files']):
                length = item.get('length', 0)
                raw_path = item.get('path', [])
                path_parts = [p.decode('utf-8', errors='ignore') if isinstance(p, bytes) else str(p) for p in raw_path]
                file_name = path_parts[-1] if path_parts else f'file_{idx}'
                if file_name.lower().endswith(video_exts):
                    downloaded_path = find_media_file(file_name)
                    has_marker = bool(downloaded_path and (os.path.exists(downloaded_path + '.done') or os.path.exists(os.path.join(DOWNLOADS_DIR, file_name + '.done')) or downloaded_path.startswith(UPLOADS_DIR)))
                    is_downloaded = bool(downloaded_path and os.path.exists(downloaded_path) and has_marker)
                    url = f"http://{HOST_IP}:{PORT}/files/{urllib.parse.quote(file_name)}" if is_downloaded else f"http://{HOST_IP}:8889/{idx}"
                    files_list.append({
                        'index': idx,
                        'name': file_name,
                        'path': '/'.join(path_parts),
                        'length': length,
                        'size': length,
                        'sizeStr': format_bytes(length),
                        'sizeFormatted': format_bytes(length),
                        'isDownloaded': is_downloaded,
                        'streamUrl': url
                    })
        else:
            name = info.get('name', b'').decode('utf-8', errors='ignore') if isinstance(info.get('name'), bytes) else str(info.get('name', ''))
            length = info.get('length', 0)
            if name.lower().endswith(video_exts):
                downloaded_path = find_media_file(name)
                has_marker = bool(downloaded_path and (os.path.exists(downloaded_path + '.done') or os.path.exists(os.path.join(DOWNLOADS_DIR, name + '.done')) or downloaded_path.startswith(UPLOADS_DIR)))
                is_downloaded = bool(downloaded_path and os.path.exists(downloaded_path) and has_marker)
                url = f"http://{HOST_IP}:{PORT}/files/{urllib.parse.quote(name)}" if is_downloaded else f"http://{HOST_IP}:8889/0"
                files_list.append({
                    'index': 0,
                    'name': name,
                    'path': name,
                    'length': length,
                    'size': length,
                    'sizeStr': format_bytes(length),
                    'sizeFormatted': format_bytes(length),
                    'isDownloaded': is_downloaded,
                    'streamUrl': url
                })
        return files_list
    except Exception as e:
        print(f"[TorrentEngine] Error parsing torrent files: {e}")
        return []


def extract_magnet_name(magnet_uri):
    """Extracts display name from magnet dn parameter or fallback xt hash."""
    if not magnet_uri or not str(magnet_uri).startswith('magnet:'):
        return None
    try:
        import urllib.parse
        parsed = urllib.parse.urlparse(magnet_uri)
        qs = urllib.parse.parse_qs(parsed.query)
        dn = qs.get('dn', [])
        if dn and dn[0]:
            return urllib.parse.unquote_plus(dn[0]).strip()
        xt = qs.get('xt', [])
        if xt and xt[0]:
            val = xt[0]
            if 'btih:' in val:
                return "Magnet_" + val.split('btih:')[-1][:12]
    except Exception:
        pass
    return None


def is_torrent_fully_downloaded(torrent_path_or_filename):
    """
    Checks whether all media files for a torrent are 100% completed on disk.
    Only returns True if verified .done markers exist on disk.
    NEVER marks complete based solely on sparse pre-allocated file size.
    """
    if not torrent_path_or_filename:
        return False
    t_path = torrent_path_or_filename if os.path.isabs(torrent_path_or_filename) else find_torrent_file(torrent_path_or_filename)
    if not t_path or not os.path.exists(t_path):
        return False

    t_name = os.path.basename(t_path)
    stem = re.sub(r'\.torrent$', '', t_name, flags=re.IGNORECASE).strip()

    # If top-level verified .done marker exists
    if os.path.exists(os.path.join(DOWNLOADS_DIR, t_name + '.done')) or \
       os.path.exists(os.path.join(DOWNLOADS_DIR, stem + '.done')):
        return True

    # Parse torrent metadata
    files = parse_torrent_files(t_path)
    if not files:
        exp_name, exp_size = get_torrent_main_file_info(t_path)
        if exp_name:
            for root, _, disk_files in os.walk(DOWNLOADS_DIR):
                if exp_name in disk_files:
                    fp = os.path.join(root, exp_name)
                    has_m = os.path.exists(fp + '.done') or os.path.exists(os.path.join(DOWNLOADS_DIR, exp_name + '.done'))
                    if has_m:
                        return True
        return False

    video_files = [f for f in files if f.get('name') and not f['name'].startswith('.pad')]
    if not video_files:
        return False

    all_done = True
    found_count = 0
    for vf in video_files:
        v_name = vf['name']
        found_fp = None
        for root, _, disk_files in os.walk(DOWNLOADS_DIR):
            if v_name in disk_files:
                found_fp = os.path.join(root, v_name)
                break
        if not found_fp:
            all_done = False
            break

        has_marker = os.path.exists(found_fp + '.done') or os.path.exists(os.path.join(DOWNLOADS_DIR, v_name + '.done'))
        if has_marker:
            found_count += 1
        else:
            all_done = False
            break

    if all_done and found_count == len(video_files):
        return True

    return False


def get_torrent_disk_progress(t_path):
    """
    Calculates progress (percentage, downloaded_bytes, total_bytes) from disk files.
    Accurately measures sparse pre-allocated files using st_blocks on Linux.
    Never returns 100% unless genuine verified .done markers exist.
    """
    if not t_path or not os.path.exists(t_path):
        return 0, 0, 0

    t_name = os.path.basename(t_path)
    stem = re.sub(r'\.torrent$', '', t_name, flags=re.IGNORECASE).strip()

    # If verified complete on disk with marker, return 100%
    if os.path.exists(os.path.join(DOWNLOADS_DIR, t_name + '.done')) or \
       os.path.exists(os.path.join(DOWNLOADS_DIR, stem + '.done')):
        files = parse_torrent_files(t_path)
        if files:
            tot = sum(f.get('length', 0) for f in files if f.get('name') and not f['name'].startswith('.pad'))
            return 100, tot, tot
        _, exp_sz = get_torrent_main_file_info(t_path)
        return 100, exp_sz, exp_sz

    files = parse_torrent_files(t_path)
    if not files:
        exp_name, exp_size = get_torrent_main_file_info(t_path)
        if exp_name and exp_size > 0:
            for root, _, disk_files in os.walk(DOWNLOADS_DIR):
                if exp_name in disk_files:
                    fp = os.path.join(root, exp_name)
                    has_done = os.path.exists(fp + '.done') or os.path.exists(os.path.join(DOWNLOADS_DIR, exp_name + '.done'))
                    if has_done:
                        return 100, exp_size, exp_size
                    st = os.stat(fp)
                    # On Linux, st_blocks * 512 gives true written bytes for sparse files
                    act = (st.st_blocks * 512) if hasattr(st, 'st_blocks') and st.st_blocks > 0 else st.st_size
                    prog = min(99, int((act / exp_size) * 100))
                    return prog, min(act, exp_size), exp_size
        return 0, 0, 0

    video_files = [f for f in files if f.get('name') and not f['name'].startswith('.pad')]
    if not video_files:
        return 0, 0, 0

    total_len = sum(f.get('length', 0) for f in video_files)
    if total_len <= 0:
        return 0, 0, 0

    downloaded_len = 0
    all_files_have_marker = True
    for vf in video_files:
        v_name = vf['name']
        v_len = vf.get('length', 0)
        found = False
        for root, _, disk_files in os.walk(DOWNLOADS_DIR):
            if v_name in disk_files:
                found = True
                fp = os.path.join(root, v_name)
                has_done = os.path.exists(fp + '.done') or os.path.exists(os.path.join(DOWNLOADS_DIR, v_name + '.done'))
                if has_done:
                    downloaded_len += v_len
                else:
                    all_files_have_marker = False
                    st = os.stat(fp)
                    act = (st.st_blocks * 512) if hasattr(st, 'st_blocks') and st.st_blocks > 0 else st.st_size
                    downloaded_len += min(v_len, act)
                break
        if not found:
            all_files_have_marker = False

    if all_files_have_marker and len(video_files) > 0:
        return 100, total_len, total_len

    prog = min(99, int((downloaded_len / total_len) * 100))
    return prog, downloaded_len, total_len


def find_downloaded_video(filename_or_query):
    """Finds a truly 100% completed video file matching a torrent in DOWNLOADS_DIR."""
    if not filename_or_query:
        return None

    # Check if torrent as a whole is complete
    t_path = find_torrent_file(filename_or_query)
    if t_path and is_torrent_fully_downloaded(t_path):
        exp_name, _ = get_torrent_main_file_info(t_path)
        if exp_name:
            for root, _, files in os.walk(DOWNLOADS_DIR):
                if exp_name in files:
                    return os.path.join(root, exp_name)
        stem = re.sub(r'\.torrent$', '', os.path.basename(t_path), flags=re.I).strip()
        cand = os.path.join(DOWNLOADS_DIR, stem)
        if os.path.exists(cand):
            return cand

    # Direct file match with .done marker
    clean_target = os.path.basename(filename_or_query).strip()
    stem = re.sub(r'\.torrent$', '', clean_target, flags=re.I).strip()
    if os.path.exists(DOWNLOADS_DIR):
        for root, _, files in os.walk(DOWNLOADS_DIR):
            for f in files:
                if f.lower().endswith(('.mkv', '.mp4', '.avi', '.mov', '.webm', '.ts')):
                    if f == clean_target or f == stem or (stem and stem.lower() in f.lower()):
                        fp = os.path.join(root, f)
                        if os.path.exists(fp + '.done') or os.path.exists(os.path.join(DOWNLOADS_DIR, f + '.done')):
                            return fp

    # Also check UPLOADS_DIR for directly uploaded video files
    if os.path.exists(UPLOADS_DIR):
        clean_target = os.path.basename(filename_or_query).strip()
        for root, _, files in os.walk(UPLOADS_DIR):
            for f in files:
                if f.lower().endswith(('.mkv', '.mp4', '.avi', '.mov', '.webm', '.ts')):
                    if f == clean_target or (stem and stem.lower() in f.lower()):
                        return os.path.join(root, f)

    return None

def delete_media_and_artifacts(filename_or_query):
    """
    Completely and recursively deletes a media file, episode, series folder,
    or torrent from disk, including all associated .done markers, .part files,
    .cues_fix files, and .torrent metadata files.
    """
    if not filename_or_query:
        return False, []

    import urllib.parse
    raw_name = urllib.parse.unquote(str(filename_or_query).strip())
    fname = os.path.basename(raw_name).strip()
    if not fname:
        return False, []

    deleted_paths = []

    removed_from_q = False
    # 1. Stop any active streaming or background download
    try:
        if 'TORRENT_MANAGER' in globals() and TORRENT_MANAGER:
            removed_from_q = TORRENT_MANAGER.remove_from_queue(fname)
    except Exception as e:
        print(f"[Delete] Warning removing from queue: {e}")

    # Build target name variations
    stem = re.sub(r'\.torrent$', '', fname, flags=re.I).strip()
    clean_stem = re.sub(r'\.(mkv|mp4|avi|mov|webm|ts)$', '', stem, flags=re.I).strip()

    target_names_lower = {
        fname.lower(),
        stem.lower(),
        clean_stem.lower(),
        (clean_stem + '.mkv').lower(),
        (clean_stem + '.mp4').lower(),
        (stem + '.mkv').lower(),
        (stem + '.mp4').lower(),
        (stem + '.torrent').lower(),
        (fname + '.torrent').lower()
    }

    dirs_to_check_for_emptiness = set()

    # 2. Check direct path via find_media_file
    direct_path = find_media_file(fname)
    if direct_path and os.path.exists(direct_path):
        try:
            if os.path.isfile(direct_path):
                os.remove(direct_path)
                deleted_paths.append(direct_path)
                print(f"[Delete] Direct file removed: {direct_path}")
                parent = os.path.dirname(direct_path)
                if parent != DOWNLOADS_DIR and parent != UPLOADS_DIR:
                    dirs_to_check_for_emptiness.add(parent)
            elif os.path.isdir(direct_path):
                shutil.rmtree(direct_path)
                deleted_paths.append(direct_path)
                print(f"[Delete] Direct directory removed: {direct_path}")
        except Exception as e:
            print(f"[Delete] Error removing direct path {direct_path}: {e}")

    # 3. Search and delete matching files in UPLOADS_DIR
    if os.path.exists(UPLOADS_DIR):
        for root, dirs, files in os.walk(UPLOADS_DIR, topdown=False):
            for f in files:
                f_lower = f.lower()
                f_stem = re.sub(r'\.torrent$', '', f_lower).strip()
                if (f_lower in target_names_lower or
                    f_stem in target_names_lower or
                    f_stem == clean_stem.lower() or
                    f_lower == (fname + '.torrent').lower() or
                    f_lower == (stem + '.torrent').lower()):
                    fp = os.path.join(root, f)
                    try:
                        os.remove(fp)
                        deleted_paths.append(fp)
                        print(f"[Delete] Removed upload: {fp}")
                    except Exception as e:
                        print(f"[Delete] Error removing upload {fp}: {e}")

    # 4. Search and delete matching files/directories in DOWNLOADS_DIR recursively
    if os.path.exists(DOWNLOADS_DIR):
        for root, dirs, files in os.walk(DOWNLOADS_DIR, topdown=False):
            # Check directories
            for d in list(dirs):
                d_lower = d.lower()
                if (d_lower in target_names_lower or
                    d_lower == stem.lower() or
                    d_lower == clean_stem.lower() or
                    d_lower == fname.lower()):
                    dp = os.path.join(root, d)
                    try:
                        shutil.rmtree(dp)
                        deleted_paths.append(dp)
                        print(f"[Delete] Removed directory: {dp}")
                    except Exception as e:
                        print(f"[Delete] Error removing directory {dp}: {e}")
                    # Also delete directory .done marker
                    for cand_done in (dp + '.done', os.path.join(DOWNLOADS_DIR, d + '.done')):
                        if os.path.exists(cand_done):
                            try:
                                os.remove(cand_done)
                                deleted_paths.append(cand_done)
                            except Exception: pass

            # Check files
            for f in list(files):
                f_lower = f.lower()
                f_noext = re.sub(r'\.(mkv|mp4|avi|mov|webm|ts)$', '', f_lower).strip()
                is_match = (
                    f_lower in target_names_lower or
                    f_noext in target_names_lower or
                    f_lower == fname.lower()
                )
                if is_match:
                    fp = os.path.join(root, f)
                    try:
                        if os.path.exists(fp):
                            os.remove(fp)
                            deleted_paths.append(fp)
                            print(f"[Delete] Removed media file: {fp}")
                    except Exception as e:
                        print(f"[Delete] Error removing file {fp}: {e}")

                    if root != DOWNLOADS_DIR:
                        dirs_to_check_for_emptiness.add(root)

                    # Also remove associated markers/sidecars
                    for sidecar in (
                        fp + '.done',
                        fp + '.part',
                        fp + '.cues_fix.mkv',
                        os.path.join(DOWNLOADS_DIR, f + '.done'),
                        os.path.join(DOWNLOADS_DIR, f_noext + '.done')
                    ):
                        if os.path.exists(sidecar):
                            try:
                                os.remove(sidecar)
                                deleted_paths.append(sidecar)
                            except Exception: pass

    # 5. Clean up any root .done markers in DOWNLOADS_DIR matching the targets
    if os.path.exists(DOWNLOADS_DIR):
        for f in os.listdir(DOWNLOADS_DIR):
            if f.endswith('.done'):
                base = f[:-5].strip().lower()
                base_noext = re.sub(r'\.(mkv|mp4|avi|mov|webm|ts)$', '', base).strip()
                if (base in target_names_lower or
                    base_noext in target_names_lower or
                    base == fname.lower() or
                    base == stem.lower() or
                    base == clean_stem.lower()):
                    fp = os.path.join(DOWNLOADS_DIR, f)
                    try:
                        os.remove(fp)
                        deleted_paths.append(fp)
                    except Exception: pass

    # 6. Check multi-file subdirectories that may now have no remaining media files
    for dpath in dirs_to_check_for_emptiness:
        if os.path.exists(dpath) and os.path.isdir(dpath):
            remaining_media = [
                x for x in os.listdir(dpath)
                if x.lower().endswith(('.mkv', '.mp4', '.avi', '.mov', '.webm', '.ts'))
                and not x.lower().endswith('.done')
            ]
            if not remaining_media:
                folder_name = os.path.basename(dpath)
                try:
                    shutil.rmtree(dpath)
                    deleted_paths.append(dpath)
                    print(f"[Delete] Cleaned up now-empty series folder: {dpath}")
                except Exception as e:
                    print(f"[Delete] Error removing empty directory {dpath}: {e}")

                # Clean up folder's .done marker in DOWNLOADS_DIR
                parent_done = os.path.join(DOWNLOADS_DIR, folder_name + '.done')
                if os.path.exists(parent_done):
                    try:
                        os.remove(parent_done)
                        deleted_paths.append(parent_done)
                    except Exception: pass

                # Clean up matching .torrent in UPLOADS_DIR
                if os.path.exists(UPLOADS_DIR):
                    for up_cand in (folder_name, folder_name + '.torrent'):
                        up_p = os.path.join(UPLOADS_DIR, up_cand)
                        if os.path.exists(up_p):
                            try:
                                os.remove(up_p)
                                deleted_paths.append(up_p)
                            except Exception: pass

    return (len(deleted_paths) > 0 or bool(removed_from_q)), deleted_paths

LANG_NAME_MAP = {
    'tam': 'Tamil', 'ta': 'Tamil',
    'tel': 'Telugu', 'te': 'Telugu',
    'hin': 'Hindi', 'hi': 'Hindi',
    'mal': 'Malayalam', 'ml': 'Malayalam',
    'kan': 'Kannada', 'kn': 'Kannada',
    'eng': 'English', 'en': 'English',
    'spa': 'Spanish', 'es': 'Spanish',
    'fra': 'French', 'fr': 'French',
    'ger': 'German', 'de': 'German',
    'ben': 'Bengali', 'bn': 'Bengali',
    'mar': 'Marathi', 'mr': 'Marathi'
}

def get_media_details(filename_or_path):
    """
    Extracts deep metadata using ffprobe: duration, video codec, and all audio streams
    with language codes, display names, codecs, and stream indices.
    Caches results in memory for high performance.
    """
    filepath = find_media_file(filename_or_path)
    if not filepath or not os.path.exists(filepath):
        tracks = get_media_audio_tracks_fallback(filename_or_path)
        return {
            "duration": 0.0,
            "duration_formatted": "Full Length",
            "video_codec": "h264",
            "audio_tracks": tracks
        }

    try:
        mtime = int(os.path.getmtime(filepath))
        fsize = os.path.getsize(filepath)
        cache_key = f"{filepath}_{mtime}_{fsize}"
        if cache_key in MEDIA_TRACKS_CACHE:
            return MEDIA_TRACKS_CACHE[cache_key]
    except Exception:
        cache_key = str(filepath)

    tracks = []
    duration = 0.0
    vcodec = 'h264'
    vcodec_set = False

    ffprobe_bin = shutil.which('ffprobe')
    if ffprobe_bin:
        try:
            cmd = [
                ffprobe_bin, '-v', 'error',
                '-show_entries', 'stream=index,codec_name,codec_type,duration:stream_tags=language,title,DURATION,duration:format=duration:format_tags=DURATION,duration',
                '-of', 'json', filepath
            ]
            res = subprocess.run(cmd, capture_output=True, text=True, timeout=12)
            if res.returncode == 0 and res.stdout:
                data = json.loads(res.stdout)
                fmt = data.get('format', {})
                try:
                    duration = float(fmt.get('duration', 0.0) or 0.0)
                except Exception:
                    duration = 0.0

                streams = data.get('streams', [])
                if duration <= 0:
                    for s in streams:
                        try:
                            d = float(s.get('duration', 0.0) or 0.0)
                            if d > 0:
                                duration = d
                                break
                        except Exception: pass
                        stags = s.get('tags', {})
                        dtag = stags.get('DURATION') or stags.get('duration')
                        if dtag and ':' in dtag:
                            try:
                                p = dtag.split(':')
                                if len(p) >= 3:
                                    val = float(p[0]) * 3600 + float(p[1]) * 60 + float(p[2])
                                    if val > 0:
                                        duration = val
                                        break
                            except Exception: pass
                if duration <= 0:
                    ftags = fmt.get('tags', {})
                    dtag = ftags.get('DURATION') or ftags.get('duration')
                    if dtag and ':' in dtag:
                        try:
                            p = dtag.split(':')
                            if len(p) >= 3:
                                val = float(p[0]) * 3600 + float(p[1]) * 60 + float(p[2])
                                if val > 0:
                                    duration = val
                        except Exception: pass

                audio_idx = 0
                for s in streams:
                    stype = s.get('codec_type')
                    if stype == 'video' and not vcodec_set:
                        vcodec = s.get('codec_name', 'h264')
                        vcodec_set = True
                    elif stype == 'audio':
                        cname = (s.get('codec_name') or 'aac').lower()
                        tags = s.get('tags', {})
                        lang_code = (tags.get('language') or 'und').strip().lower()
                        stream_title = (tags.get('title') or '').strip()

                        # Human friendly language name
                        lang_name = LANG_NAME_MAP.get(lang_code, lang_code.upper() if lang_code != 'und' else 'Main Audio')
                        if lang_name == 'UND':
                            lang_name = 'Main Audio'

                        # Build display title e.g. "Tamil (DD+ 5.1)" or "Telugu (AAC 2.0)"
                        codec_display = cname.upper()
                        if 'eac3' in cname: codec_display = 'DD+'
                        elif 'ac3' in cname: codec_display = 'DD'
                        elif 'dts' in cname: codec_display = 'DTS'

                        display_name = f"{lang_name}"
                        if '5.1' in stream_title or 'ATMOS' in stream_title.upper() or '640' in stream_title:
                            display_name += f" ({codec_display} 5.1)"
                        elif '2.0' in stream_title or 'stereo' in stream_title.lower() or cname == 'aac':
                            display_name += f" ({codec_display} 2.0)"
                        else:
                            display_name += f" ({codec_display})"

                        tracks.append({
                            'index': audio_idx,
                            'stream_idx': s.get('index', audio_idx + 1),
                            'code': lang_code,
                            'name': display_name,
                            'codec': cname,
                            'title': stream_title
                        })
                        audio_idx += 1
        except Exception as e:
            print(f"[MediaInfo] ffprobe error on '{filepath}': {e}")

    # Fallback if ffprobe produced nothing or wasn't installed
    if not tracks:
        tracks = get_media_audio_tracks_fallback(filepath)

    dur_hours = int(duration // 3600)
    dur_mins = int((duration % 3600) // 60)
    dur_secs = int(duration % 60)

    if dur_hours > 0:
        dur_str = f"{dur_hours}h {dur_mins:02d}m"
        dur_hms = f"{dur_hours:02d}:{dur_mins:02d}:{dur_secs:02d}"
    elif dur_mins > 0:
        dur_str = f"{dur_mins}m {dur_secs:02d}s"
        dur_hms = f"00:{dur_mins:02d}:{dur_secs:02d}"
    elif dur_secs > 0:
        dur_str = f"{dur_secs}s"
        dur_hms = f"00:00:{dur_secs:02d}"
    else:
        dur_str = "Full Length"
        dur_hms = "--:--:--"

    info = {
        "duration": duration,
        "duration_formatted": dur_str,
        "duration_hms": dur_hms,
        "video_codec": vcodec,
        "audio_tracks": tracks
    }
    try:
        if tracks or os.path.getsize(filepath) > 10 * 1024 * 1024:
            MEDIA_TRACKS_CACHE[cache_key] = info
    except Exception:
        pass
    return info

def get_video_thumbnail(filepath):
    """
    Generates or retrieves a cached JPEG thumbnail for a video file using ffmpeg.
    Caches the image in THUMBNAILS_DIR based on filename + mtime hash.
    """
    if not filepath or not os.path.exists(filepath):
        return None
    try:
        mtime = os.path.getmtime(filepath)
        fsize = os.path.getsize(filepath)
        file_hash = hashlib.md5(f"{os.path.basename(filepath)}-{mtime}-{fsize}".encode()).hexdigest()
        thumb_filename = f"thumb_{file_hash}.jpg"
        thumb_path = os.path.join(THUMBNAILS_DIR, thumb_filename)

        if os.path.exists(thumb_path) and os.path.getsize(thumb_path) > 0:
            return thumb_path

        ffmpeg_bin = shutil.which('ffmpeg') or 'ffmpeg'
        seek_sec = "15"
        cache_key = f"{filepath}_{int(mtime)}_{fsize}"
        if cache_key in MEDIA_TRACKS_CACHE:
            dur = MEDIA_TRACKS_CACHE[cache_key].get("duration", 0)
            if dur > 30:
                seek_sec = str(int(min(dur * 0.1, 120)))

        cmd = [
            ffmpeg_bin, '-hide_banner', '-loglevel', 'error', '-y',
            '-ss', seek_sec,
            '-i', filepath,
            '-vframes', '1',
            '-q:v', '3',
            '-vf', 'scale=480:-1',
            thumb_path
        ]
        res = subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=8)
        if res.returncode == 0 and os.path.exists(thumb_path) and os.path.getsize(thumb_path) > 0:
            return thumb_path

        cmd_fallback = [
            ffmpeg_bin, '-hide_banner', '-loglevel', 'error', '-y',
            '-ss', '1',
            '-i', filepath,
            '-vframes', '1',
            '-q:v', '3',
            '-vf', 'scale=480:-1',
            thumb_path
        ]
        res2 = subprocess.run(cmd_fallback, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=6)
        if res2.returncode == 0 and os.path.exists(thumb_path) and os.path.getsize(thumb_path) > 0:
            return thumb_path
    except Exception as e:
        print(f"[Thumbnail] Generation error for '{filepath}': {e}")
    return None

def get_media_audio_tracks_fallback(filename_or_path):
    """Fallback EBML / filename tag parsing if ffprobe is unavailable."""
    filepath = find_media_file(filename_or_path)
    clean = os.path.basename(filename_or_path)
    audio_tracks = []
    if filepath and os.path.exists(filepath):
        try:
            with open(filepath, 'rb') as f:
                data = f.read(300000)
            raw_matches = re.findall(b'\\x22\\xb5\\x9c\\x83([a-z]{3})', data)
            idx = 0
            for m in raw_matches:
                code = m.decode('ascii', errors='ignore').strip().lower()
                if code and code != 'und':
                    name = LANG_NAME_MAP.get(code, code.upper())
                    audio_tracks.append({
                        'index': idx,
                        'stream_idx': idx + 1,
                        'code': code,
                        'name': name,
                        'codec': 'unknown'
                    })
                    idx += 1
        except Exception:
            pass

    if not audio_tracks:
        m = re.search(r'\[(.*?)\]', clean)
        if m:
            raw_langs = re.split(r'[\+\,\/\|\s]+', m.group(1))
            idx = 0
            for rl in raw_langs:
                low = rl.strip().lower()
                if low in LANG_NAME_MAP:
                    audio_tracks.append({
                        'index': idx,
                        'stream_idx': idx + 1,
                        'code': low,
                        'name': LANG_NAME_MAP[low],
                        'codec': 'unknown'
                    })
                    idx += 1

    return audio_tracks

def get_media_audio_tracks(filename_or_path):
    """Detects embedded audio language tracks from MKV / MP4 container headers."""
    details = get_media_details(filename_or_path)
    return details.get("audio_tracks", [])



def clean_media_title(raw_name):
    """Cleans up raw torrent / movie filenames into readable display titles."""
    if not raw_name:
        return "Unknown"
    str_name = str(raw_name).strip()
    if str_name.startswith("magnet:"):
        dn = extract_magnet_name(str_name)
        if dn:
            return clean_media_title(dn)
        return "Magnet Stream"
    t = re.sub(r'^www\.[a-zA-Z0-9-]+\.[a-zA-Z]+\s*-\s*', '', str_name, flags=re.I)
    t = re.sub(r'\.torrent$', '', t, flags=re.I)
    t = re.sub(r'\.mkv$', '', t, flags=re.I)
    t = re.sub(r'\.mp4$', '', t, flags=re.I)
    t = re.sub(r'\.avi$', '', t, flags=re.I)
    return t.strip()


class TorrentStreamManager:
    def __init__(self, host_ip=None):
        self.host_ip = host_ip or HOST_IP
        self.process = None  # Active Highest Priority stream process
        self.current_stream_url = None
        self.current_title = ""
        self.current_torrent = None
        self.current_file_idx = None
        self.stats = {
            "name": "",
            "title": "",
            "speed": "0 KB/s",
            "upload_speed": "0 B/s (Seeding Stopped)",
            "downloaded": "0 MB",
            "total": "0 GB",
            "peers": 0,
            "progress": 0,
            "timeRemaining": "",
            "status": "Idle"
        }

        # Priority Queue System
        self.queue = []            # list of queue dicts
        self.bg_downloads = {}     # backward compatibility mapping: title -> { proc, torrent, title, stats }
        self.active_bg_proc = None # Active Normal Priority background download process
        self.active_bg_title = None
        self.lock = threading.RLock()
        self.stop_worker = False

        # Scan existing torrents in uploads on startup
        self.scan_and_enqueue_existing()

        # Start autonomous queue worker loop (runs independently on Server)
        self.worker_thread = threading.Thread(target=self._queue_worker_loop, daemon=True)
        self.worker_thread.start()

    def scan_and_enqueue_existing(self):
        """Scans UPLOADS_DIR on startup for .torrent files and enqueues incomplete ones for idle downloading."""
        try:
            if not os.path.exists(UPLOADS_DIR):
                return
            torrent_files = [f for f in os.listdir(UPLOADS_DIR) if f.lower().endswith('.torrent')]
            # Sort by modification time ascending so newer uploads are enqueued last and placed at the head of the queue
            torrent_files.sort(key=lambda f: os.path.getmtime(os.path.join(UPLOADS_DIR, f)))
            for f in torrent_files:
                t_path = os.path.join(UPLOADS_DIR, f)
                if is_torrent_fully_downloaded(t_path):
                    clean = clean_media_title(f)
                    print(f"[Queue] '{clean}' is ALREADY 100% completed on disk. Skipping startup queue.")
                    continue
                self.enqueue_torrent(t_path, filename=f, high_priority=False)
        except Exception as e:
            print(f"[Queue] Error scanning uploads on startup: {e}")

    def enqueue_torrent(self, torrent_path_or_magnet, filename=None, high_priority=False):
        """Enqueues a torrent for background download. Runs independently of TV status."""
        with self.lock:
            fname = filename or (extract_magnet_name(torrent_path_or_magnet) if str(torrent_path_or_magnet).startswith("magnet:") else os.path.basename(torrent_path_or_magnet))
            clean = clean_media_title(fname)

            # Check if video is ALREADY in DOWNLOADS_DIR with .done marker or full size
            if is_torrent_fully_downloaded(torrent_path_or_magnet) or find_downloaded_video(fname):
                print(f"[Queue] '{clean}' is ALREADY 100% completed on disk. Skipping download queue.")
                return False

            # Check if already in queue
            for item in self.queue:
                if item["filename"] == fname or item["torrent_path"] == torrent_path_or_magnet:
                    # If previously marked completed but not actually on disk, revive it
                    item["is_paused"] = False
                    item["retry_count"] = 0
                    if item.get("completed", False) and not find_downloaded_video(fname):
                        item["completed"] = False
                        item["progress"] = 0
                        item["priority"] = "HIGHEST" if high_priority else "QUEUED"
                        item["status"] = "Highest Priority (Queued)" if high_priority else "Queued in Background"
                    if high_priority and item["priority"] != "HIGHEST":
                        item["priority"] = "HIGHEST"
                        item["status"] = "Highest Priority (Queued)"
                        self.queue.remove(item)
                        self.queue.insert(0, item)
                    elif not high_priority:
                        # Move to front of queued items so user's newly uploaded torrent starts next (before LOW items)
                        self.queue.remove(item)
                        insert_idx = 0
                        for i, q in enumerate(self.queue):
                            if q.get("priority") == "HIGHEST":
                                insert_idx = i + 1
                            else:
                                break
                        low_idx = next((i for i, q in enumerate(self.queue) if q.get("priority") == "LOW"), len(self.queue))
                        insert_idx = min(insert_idx, low_idx)
                        self.queue.insert(insert_idx, item)
                    print(f"[Queue] Updated existing queue item for '{clean}' (Priority: {item['priority']})")
                    try:
                        broadcast_message({"type": "torrent_queue_update", "queue": self.get_queue()})
                    except Exception: pass
                    return True

            exp_size = 0
            if not str(torrent_path_or_magnet).startswith("magnet:") and os.path.exists(torrent_path_or_magnet):
                _, exp_size = get_torrent_main_file_info(torrent_path_or_magnet)

            item = {
                "id": str(uuid.uuid4())[:8],
                "torrent_path": torrent_path_or_magnet,
                "filename": fname,
                "clean_title": clean,
                "priority": "HIGHEST" if high_priority else "QUEUED",
                "status": "Highest Priority (Streaming)" if high_priority else "Queued in Background",
                "progress": 0,
                "speed": "0 B/s",
                "upload_speed": "0 B/s (Active)",
                "downloaded": "0 B",
                "total": format_bytes(exp_size) if exp_size > 0 else "Calculating...",
                "peers": 0,
                "time_remaining": "Calculating...",
                "completed": False,
                "is_active_stream": False,
                "stream_url": None,
                "retry_count": 0,
                "created_at": time.time()
            }

            if high_priority:
                self.queue.insert(0, item)
            else:
                # Place before older queued items so newly uploaded torrent starts next in idle mode,
                # but always place before any LOW priority items!
                insert_idx = 0
                for i, q in enumerate(self.queue):
                    if q.get("priority") == "HIGHEST":
                        insert_idx = i + 1
                    else:
                        break
                low_idx = next((i for i, q in enumerate(self.queue) if q.get("priority") == "LOW"), len(self.queue))
                insert_idx = min(insert_idx, low_idx)
                self.queue.insert(insert_idx, item)

                # If an active background download is currently LOW priority, yield immediately so normal item runs
                if self.active_bg_proc and self.active_bg_title:
                    act = next((q for q in self.queue if q["filename"] == self.active_bg_title), None)
                    if act and act.get("priority") == "LOW":
                        print(f"[Queue] Pausing active LOW priority download '{self.active_bg_title}' to download newly queued item '{clean}'.")
                        self._kill_bg_download()

            print(f"[Queue] Enqueued torrent: '{clean}' (Priority: {item['priority']})")
            try:
                broadcast_message({"type": "torrent_queue_update", "queue": self.get_queue()})
            except Exception: pass
            return True

    def start_torrent(self, torrent_path_or_magnet, title=None, file_idx=None):
        """
        Highest Priority: When user opens or plays a video, immediately prioritize and stream it.
        Suspends any normal background download to allocate 100% bandwidth to video playback.
        """
        with self.lock:
            fname = title or (extract_magnet_name(torrent_path_or_magnet) if str(torrent_path_or_magnet).startswith("magnet:") else os.path.basename(torrent_path_or_magnet))
            clean_title = clean_media_title(fname)

            # Enqueue into queue so it is tracked in downloads dashboard and queue worker
            self.enqueue_torrent(torrent_path_or_magnet, filename=fname, high_priority=True)

            # Check if specific episode is ALREADY 100% in DOWNLOADS_DIR
            if file_idx is not None and torrent_path_or_magnet and os.path.exists(torrent_path_or_magnet):
                try:
                    t_files = parse_torrent_files(torrent_path_or_magnet)
                    if t_files and 0 <= file_idx < len(t_files):
                        target_ep = t_files[file_idx]
                        ep_name = target_ep.get("name")
                        if ep_name:
                            ep_found = find_media_file(ep_name)
                            ep_has_marker = bool(ep_found and (os.path.exists(ep_found + '.done') or os.path.exists(os.path.join(DOWNLOADS_DIR, ep_name + '.done')) or ep_found.startswith(UPLOADS_DIR)))
                            if ep_found and os.path.exists(ep_found) and ep_has_marker:
                                import urllib.parse
                                direct_ep_url = f"http://{self.host_ip}:{PORT}/files/{urllib.parse.quote(os.path.basename(ep_found))}"
                                print(f"[TorrentEngine] Episode #{file_idx} '{ep_name}' is ALREADY 100% DOWNLOADED at: {ep_found}")
                                broadcast_message({
                                    "type": "torrent_stream_started",
                                    "streamUrl": direct_ep_url,
                                    "title": ep_name,
                                    "isDownloaded": True
                                })
                                return direct_ep_url
                except Exception as ep_err:
                    print(f"[TorrentEngine] Error checking episode on disk: {ep_err}")

            # Check if video is ALREADY 100% in DOWNLOADS_DIR
            downloaded = find_downloaded_video(clean_title)
            if downloaded and not downloaded.lower().endswith('.torrent'):
                v_name = os.path.basename(downloaded)
                v_size = os.path.getsize(downloaded)
                import urllib.parse
                encoded = urllib.parse.quote(v_name)
                stream_url = f"http://{self.host_ip}:{PORT}/files/{encoded}"
                print(f"[TorrentEngine] Torrent '{clean_title}' is ALREADY 100% DOWNLOADED at: {downloaded}")
                print(f"[TorrentEngine] Direct HTTP streaming URL: {stream_url}")

                self.stop()
                self.current_stream_url = stream_url
                self.current_title = v_name
                self.current_torrent = downloaded
                self.stats = {
                    "name": v_name,
                    "title": v_name,
                    "speed": "0 B/s (Completed)",
                    "upload_speed": "0 B/s (Seeding Stopped)",
                    "downloaded": format_bytes(v_size),
                    "total": format_bytes(v_size),
                    "peers": 0,
                    "progress": 100,
                    "timeRemaining": "0s",
                    "status": "Downloaded 100% (Ready to Stream)"
                }
                broadcast_message({
                    "type": "torrent_stream_started",
                    "streamUrl": stream_url,
                    "title": v_name,
                    "isDownloaded": True
                })
                return stream_url

            # If already running as the active stream
            if self.process and self.current_torrent == torrent_path_or_magnet:
                target_url = f"http://{self.host_ip}:{TORRENT_STREAM_PORT}/{file_idx}" if file_idx is not None else self.current_stream_url
                if self.current_stream_url:
                    broadcast_message({
                        "type": "torrent_stream_started",
                        "streamUrl": target_url or self.current_stream_url,
                        "title": clean_title
                    })
                    return target_url or self.current_stream_url

            # HIGHEST PRIORITY: If a normal background download is running, pause it immediately
            if self.active_bg_proc:
                print(f"[Queue] Yielding background download for '{self.active_bg_title}' to prioritize video stream.")
                self._kill_bg_download()

            self.stop()
            self.current_torrent = torrent_path_or_magnet
            self.current_title = clean_title
            self.current_file_idx = file_idx
            self.current_stream_url = None
            self.stats = {
                "name": clean_title,
                "title": clean_title,
                "speed": "Connecting...",
                "upload_speed": "0 B/s (Seeding Stopped)",
                "downloaded": "0 MB",
                "total": "Calculating...",
                "peers": 0,
                "progress": 1,
                "timeRemaining": "connecting...",
                "status": "Highest Priority (Downloading & Streaming)"
            }

            # Update queue item to HIGHEST priority
            for item in self.queue:
                if item["torrent_path"] == torrent_path_or_magnet or item["filename"] == os.path.basename(torrent_path_or_magnet):
                    item["priority"] = "HIGHEST"
                    item["status"] = "Highest Priority (Downloading & Streaming)"
                    item["is_active_stream"] = True

            cmd = ["node", os.path.join(BASE_DIR, "torrent_engine.mjs"), torrent_path_or_magnet]
            if file_idx is not None:
                cmd.append(f"--file-idx={file_idx}")
            print(f"[TorrentEngine] Starting sequential download & stream (HIGHEST PRIORITY) for: {clean_title} (file_idx={file_idx})")

            try:
                self.process = subprocess.Popen(
                    cmd,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.STDOUT,
                    text=True,
                    bufsize=1,
                    cwd=BASE_DIR
                )
                self.current_stream_url = f"http://{self.host_ip}:{TORRENT_STREAM_PORT}/{file_idx if file_idx is not None else ''}"
                threading.Thread(target=self._monitor_stream, args=(self.process,), daemon=True).start()
                return self.current_stream_url
            except Exception as e:
                print(f"[TorrentEngine] Error starting torrent_engine: {e}")
                return None

    def _monitor_stream(self, proc):
        import urllib.parse
        while proc and proc.poll() is None:
            try:
                line = proc.stdout.readline()
                if not line:
                    break
                line_str = line.strip()

                if line_str.startswith("[ENGINE_STREAM_URL]"):
                    url = line_str.replace("[ENGINE_STREAM_URL]", "").strip()
                    self.current_stream_url = url
                    print(f"[TorrentEngine] TV Stream URL confirmed: {url}")
                    broadcast_message({
                        "type": "torrent_stream_started",
                        "streamUrl": url,
                        "title": self.current_title
                    })

                elif line_str.startswith("[ENGINE_DOWNLOADED_FILE]"):
                    v_name = line_str.replace("[ENGINE_DOWNLOADED_FILE]", "").strip()
                    encoded = urllib.parse.quote(v_name)
                    direct_url = f"http://{self.host_ip}:{PORT}/files/{encoded}"
                    self.current_stream_url = direct_url
                    done_path = os.path.join(DOWNLOADS_DIR, v_name + '.done')
                    try:
                        with open(done_path, 'w') as df:
                            df.write('1')
                        fp = find_media_file(v_name)
                        if fp: ensure_mkv_cues(fp)
                    except Exception:
                        pass
                    print(f"[TorrentEngine] 100% Downloaded! Direct HTTP stream available: {direct_url}")
                    broadcast_message({
                        "type": "torrent_stream_started",
                        "streamUrl": direct_url,
                        "title": v_name,
                        "isDownloaded": True
                    })

                elif line_str.startswith("[ENGINE_STOP_SEEDING]"):
                    with self.lock:
                        self.stats["upload_speed"] = "0 B/s (Seeding Stopped)"
                        self.stats["status"] = "Completed (Seeding Stopped)"
                        self.stats["progress"] = 100
                        self.stats["completed"] = True

                elif line_str.startswith("[ENGINE_STATS]"):
                    payload = line_str.replace("[ENGINE_STATS]", "").strip()
                    try:
                        st = json.loads(payload)
                        with self.lock:
                            real_name = st.get("name")
                            if real_name and not real_name.startswith("magnet:"):
                                if not self.current_title or self.current_title in ("Magnet Stream", "Magnet Download"):
                                    self.current_title = clean_media_title(real_name)
                            self.stats = {
                                "name": st.get("name", self.current_title),
                                "title": self.current_title,
                                "speed": st.get("downloadSpeed", "0 B/s"),
                                "upload_speed": st.get("uploadSpeed", "0 B/s (Seeding Stopped)"),
                                "downloaded": st.get("downloaded", "0 B"),
                                "total": st.get("total", "0 B"),
                                "peers": st.get("peers", 0),
                                "progress": st.get("progress", 0),
                                "timeRemaining": st.get("timeRemaining", ""),
                                "status": st.get("status", "Active")
                            }
                            # Sync to queue item
                            for item in self.queue:
                                if self.current_torrent and (item["torrent_path"] == self.current_torrent or item["filename"] in self.current_torrent):
                                    if real_name and not real_name.startswith("magnet:") and item["filename"] in ("Magnet Stream", "Magnet Download"):
                                        item["filename"] = real_name
                                        item["clean_title"] = clean_media_title(real_name)
                                    item["progress"] = self.stats["progress"]
                                    item["speed"] = self.stats["speed"]
                                    item["upload_speed"] = self.stats["upload_speed"]
                                    item["downloaded"] = self.stats["downloaded"]
                                    item["total"] = self.stats["total"]
                                    item["peers"] = self.stats["peers"]
                                    item["time_remaining"] = self.stats["timeRemaining"]
                                    item["status"] = self.stats["status"]
                                    if self.stats["progress"] >= 100:
                                        item["completed"] = True
                                        item["priority"] = "Completed"

                        broadcast_message({
                            "type": "torrent_stats_update",
                            "name": self.stats["name"],
                            "title": self.current_title,
                            "speed": self.stats["speed"],
                            "downloaded": self.stats["downloaded"],
                            "total": self.stats["total"],
                            "peers": self.stats["peers"],
                            "progress": self.stats["progress"],
                            "timeRemaining": self.stats["timeRemaining"],
                            "status": self.stats["status"]
                        })
                    except Exception:
                        pass
                else:
                    if line_str:
                        print(f"[TorrentEngineLog] {line_str}")
            except Exception:
                break

    def _kill_port_8889(self):
        try:
            if sys.platform == 'win32':
                out = subprocess.check_output("netstat -ano", shell=True, text=True)
                for line in out.splitlines():
                    if ':8889 ' in line and ('LISTENING' in line or 'ESTABLISHED' in line):
                        parts = line.strip().split()
                        pid = parts[-1]
                        if pid.isdigit() and int(pid) != os.getpid():
                            subprocess.run(f"taskkill /F /PID {pid}", shell=True, capture_output=True)
            else:
                subprocess.run(["fuser", "-k", "8889/tcp"], capture_output=True)
        except Exception:
            pass

    def _kill_bg_download(self):
        """Terminates or pauses normal priority background download."""
        if self.active_bg_proc:
            try:
                if sys.platform == 'win32':
                    subprocess.run(["taskkill", "/F", "/T", "/PID", str(self.active_bg_proc.pid)], capture_output=True)
                else:
                    self.active_bg_proc.terminate()
                    try:
                        self.active_bg_proc.wait(timeout=1)
                    except subprocess.TimeoutExpired:
                        self.active_bg_proc.kill()
            except Exception:
                try: self.active_bg_proc.kill()
                except Exception: pass

            if self.active_bg_title:
                for item in self.queue:
                    if item["filename"] == self.active_bg_title and not item.get("completed", False):
                        if item.get("priority") == "LOW":
                            item["status"] = "Low Priority (Queued Last)"
                        else:
                            item["priority"] = "QUEUED"
                            item["status"] = "Queued in Background"
                        item["speed"] = "0 B/s"

            self.active_bg_proc = None
            self.active_bg_title = None

    def start_background_download(self, torrent_path_or_magnet, title=None):
        """Public method to start background download via queue."""
        fname = title or (extract_magnet_name(torrent_path_or_magnet) if str(torrent_path_or_magnet).startswith("magnet:") else os.path.basename(torrent_path_or_magnet))
        return self.enqueue_torrent(torrent_path_or_magnet, filename=fname, high_priority=False)

    def _queue_worker_loop(self):
        """
        Autonomous priority queue manager loop running on Server.
        - Highest priority: Active stream running -> normal downloads yield.
        - Idle mode: When no video is playing, automatically download incomplete queue items.
        - When download completes, stop seeding and start next item.
        """
        last_scan_time = 0
        while not self.stop_worker:
            try:
                time.sleep(1.5)
                # Periodically scan uploads directory for newly uploaded torrent files
                if time.time() - last_scan_time > 15:
                    last_scan_time = time.time()
                    try:
                        self.scan_and_enqueue_existing()
                    except Exception:
                        pass
                with self.lock:
                    # 0. Sync completion status against disk for all queue items
                    for item in list(self.queue):
                        if not item.get("completed", False):
                            if is_torrent_fully_downloaded(item.get("torrent_path")) or find_downloaded_video(item.get("filename")):
                                item["completed"] = True
                                item["progress"] = 100
                                item["speed"] = "0 B/s"
                                item["upload_speed"] = "0 B/s (Seeding Stopped)"
                                item["status"] = "Completed (Seeding Stopped)"
                                item["priority"] = "Completed"
                                print(f"[Queue] Verified completed on disk: {item['filename']}")

                    # 1. If active stream (HIGHEST PRIORITY) is running and downloading, keep normal downloads paused
                    if self.process and self.process.poll() is None:
                        is_stream_downloading = (self.stats.get("progress", 0) < 100) and not self.stats.get("completed", False)
                        if is_stream_downloading:
                            if self.active_bg_proc and self.active_bg_proc.poll() is None:
                                print("[Queue] Active stream running and downloading. Suspending background download.")
                                self._kill_bg_download()
                            continue

                    # 1b. If the currently running background download is 100% completed on disk, terminate it immediately!
                    if self.active_bg_proc and self.active_bg_proc.poll() is None and self.active_bg_title:
                        is_active_done = bool(is_torrent_fully_downloaded(self.active_bg_title)) or bool(find_downloaded_video(self.active_bg_title))
                        active_item = next((q for q in self.queue if q["filename"] == self.active_bg_title), None)
                        if is_active_done or (active_item and active_item.get("completed", False)):
                            print(f"[Queue] Active background download '{self.active_bg_title}' is 100% completed on disk. Releasing background worker.")
                            if active_item:
                                active_item["completed"] = True
                                active_item["progress"] = 100
                                active_item["speed"] = "0 B/s"
                                active_item["upload_speed"] = "0 B/s (Seeding Stopped)"
                                active_item["status"] = "Completed (Seeding Stopped)"
                                active_item["priority"] = "Completed"
                            self._kill_bg_download()
                            continue

                    # 2. Check if background download process finished
                    if self.active_bg_proc:
                        if self.active_bg_proc.poll() is not None:
                            exit_code = self.active_bg_proc.poll()
                            print(f"[Queue] Background download process exited (code={exit_code}) for: {self.active_bg_title}")
                            if self.active_bg_title:
                                is_actually_done = bool(find_downloaded_video(self.active_bg_title)) or bool(is_torrent_fully_downloaded(self.active_bg_title))
                                for item in self.queue:
                                    if item["filename"] == self.active_bg_title:
                                        if is_actually_done or item.get("completed", False):
                                            item["completed"] = True
                                            item["progress"] = 100
                                            item["speed"] = "0 B/s"
                                            item["upload_speed"] = "0 B/s (Seeding Stopped)"
                                            item["status"] = "Completed (Seeding Stopped)"
                                            item["priority"] = "Completed"
                                            print(f"[Queue] Background download 100% verified completed on disk: {self.active_bg_title}")
                                        else:
                                            # Process exited or crashed without completing
                                            if not item.get("is_paused", False):
                                                item["completed"] = False
                                                item["speed"] = "0 B/s"
                                                item["upload_speed"] = "0 B/s (Seeding Stopped)"
                                                item["priority"] = "QUEUED"
                                                item["retry_count"] = item.get("retry_count", 0) + 1
                                                item["status"] = f"Queued (Retry #{item['retry_count']})"
                                                print(f"[Queue] Process exited without completion (retries: {item['retry_count']}). Keeping queued: {self.active_bg_title}")
                                            else:
                                                # Item was paused by user! Retain paused state!
                                                item["completed"] = False
                                                item["speed"] = "0 B/s (Paused)"
                                                item["upload_speed"] = "0 B/s (Paused)"
                                                item["status"] = "Paused"
                                                print(f"[Queue] Process terminated because download was paused: {self.active_bg_title}")
                            self.active_bg_proc = None
                            self.active_bg_title = None

                    # 2b. Stall detection and automatic queue rotation
                    if self.active_bg_proc and self.active_bg_proc.poll() is None and self.active_bg_title:
                        active_item = next((q for q in self.queue if q["filename"] == self.active_bg_title), None)
                        if active_item and not active_item.get("completed", False):
                            now = time.time()
                            started_at = active_item.get("started_at", now)
                            last_prog = active_item.get("last_progress_time", now)
                            # Check if other incomplete items are waiting in queue
                            other_pending = [q for q in self.queue if not q.get("completed", False) and q["filename"] != self.active_bg_title and q.get("retry_count", 0) < 5]
                            if other_pending:
                                # Grace period of 30 seconds before checking stall, then 45 seconds of no progress
                                if (now - started_at > 30) and (now - last_prog > 45):
                                    print(f"[Queue] Stall detected for '{self.active_bg_title}' (0 B/s for 45s). Rotating to next queued download: '{other_pending[0]['clean_title']}'")
                                    self._kill_bg_download()
                                    if active_item in self.queue:
                                        self.queue.remove(active_item)
                                        self.queue.append(active_item)
                                    active_item["status"] = "Queued (Waiting for Peers - Rotated)"
                                    active_item["speed"] = "0 B/s (Waiting)"
                                    active_item["last_progress_time"] = now
                            else:
                                # When this is the only active torrent but 0 peers, show clear status
                                if active_item.get("peers", 0) == 0:
                                    active_item["status"] = "Connecting to Peers (0 peers)"
                                    active_item["speed"] = "0 B/s"

                    # 2c. If current active background download is LOW priority, but higher-priority items are queued, yield!
                    if self.active_bg_proc and self.active_bg_title:
                        active_item = next((q for q in self.queue if q["filename"] == self.active_bg_title), None)
                        if active_item and active_item.get("priority") == "LOW":
                            has_higher = any(
                                not q.get("completed", False) and q["filename"] != self.active_bg_title and q.get("priority") != "LOW" and q.get("retry_count", 0) < 5
                                for q in self.queue
                            )
                            if has_higher:
                                print(f"[Queue] Yielding active LOW priority download '{self.active_bg_title}' to download higher priority items first.")
                                self._kill_bg_download()
                                active_item["status"] = "Low Priority (Queued Last)"
                                continue

                    # 3. IDLE MODE: If no stream and no background download running, start next incomplete item
                    # Normal items ALWAYS download before Low priority items! ("will download last")
                    if not self.active_bg_proc:
                        next_item = None
                        # Separate candidates: normal items first, low items last (skip paused items)
                        normal_candidates = [
                            item for item in self.queue
                            if not item.get("completed", False) and not item.get("is_paused", False) and item.get("priority") != "LOW" and item.get("retry_count", 0) < 5
                        ]
                        low_candidates = [
                            item for item in self.queue
                            if not item.get("completed", False) and not item.get("is_paused", False) and item.get("priority") == "LOW" and item.get("retry_count", 0) < 5
                        ]

                        for item in (normal_candidates + low_candidates):
                            if is_torrent_fully_downloaded(item["torrent_path"]) or find_downloaded_video(item["filename"]):
                                item["completed"] = True
                                item["progress"] = 100
                                item["speed"] = "0 B/s"
                                item["upload_speed"] = "0 B/s (Seeding Stopped)"
                                item["status"] = "Completed (Seeding Stopped)"
                                item["priority"] = "Completed"
                                continue
                            next_item = item
                            break

                        if next_item:
                            self._start_normal_bg_download(next_item)

            except Exception as e:
                print(f"[Queue Worker Exception] {e}")

    def _start_normal_bg_download(self, item):
        clean_title = item["clean_title"]
        torrent_path = item["torrent_path"]
        print(f"[Queue] [Idle Mode] Starting normal priority background download for: {clean_title}")
        cmd = ["node", os.path.join(BASE_DIR, "torrent_engine.mjs"), torrent_path, "--download-only"]
        try:
            proc = subprocess.Popen(
                cmd,
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                text=True,
                bufsize=1,
                cwd=BASE_DIR
            )
            self.active_bg_proc = proc
            self.active_bg_title = item["filename"]
            is_low = (item.get("priority") == "LOW")
            item["priority"] = "LOW" if is_low else "NORMAL"
            item["status"] = "Downloading (Low Priority)" if is_low else "Downloading (Normal Priority)"
            item["started_at"] = time.time()
            item["last_progress_time"] = time.time()
            item["last_downloaded_str"] = item.get("downloaded", "0 B")
            self.bg_downloads[item["filename"]] = {
                "proc": proc,
                "torrent": torrent_path,
                "title": clean_title,
                "stats": item
            }

            threading.Thread(target=self._monitor_bg_stream, args=(proc, item), daemon=True).start()
        except Exception as e:
            print(f"[Queue] Error launching background download for {clean_title}: {e}")

    def _monitor_bg_stream(self, proc, item):
        while proc and proc.poll() is None:
            try:
                line = proc.stdout.readline()
                if not line:
                    break
                line_str = line.strip()

                if line_str.startswith("[ENGINE_DOWNLOADED_FILE]"):
                    v_name = line_str.replace("[ENGINE_DOWNLOADED_FILE]", "").strip()
                    done_path = os.path.join(DOWNLOADS_DIR, v_name + '.done')
                    try:
                        with open(done_path, 'w') as df:
                            df.write('1')
                        fp = find_media_file(v_name)
                        if fp: ensure_mkv_cues(fp)
                    except Exception:
                        pass
                    print(f"[Queue] Background Download 100% completed: {v_name}")

                elif line_str.startswith("[ENGINE_STOP_SEEDING]") or line_str.startswith("[ENGINE_BG_COMPLETE]"):
                    item["completed"] = True
                    item["progress"] = 100
                    item["speed"] = "0 B/s"
                    item["upload_speed"] = "0 B/s (Seeding Stopped)"
                    item["status"] = "Completed (Seeding Stopped)"
                    item["priority"] = "Completed"

                elif line_str.startswith("[ENGINE_STATS]"):
                    payload = line_str.replace("[ENGINE_STATS]", "").strip()
                    try:
                        st = json.loads(payload)
                        with self.lock:
                            real_name = st.get("name")
                            if real_name and not real_name.startswith("magnet:") and item["filename"] in ("Magnet Stream", "Magnet Download"):
                                item["filename"] = real_name
                                item["clean_title"] = clean_media_title(real_name)
                            item["progress"] = st.get("progress", item.get("progress", 0))
                            item["speed"] = st.get("downloadSpeed", "0 B/s")
                            item["upload_speed"] = st.get("uploadSpeed", "0 B/s")
                            dl_str = st.get("downloaded", item.get("downloaded", "0 B"))
                            if dl_str != item.get("last_downloaded_str"):
                                item["last_downloaded_str"] = dl_str
                                item["last_progress_time"] = time.time()
                            spd_str = item["speed"].strip().lower()
                            if spd_str and not spd_str.startswith("0 ") and not spd_str.startswith("0.0 ") and spd_str != "0 b/s":
                                item["last_progress_time"] = time.time()
                            item["downloaded"] = dl_str
                            item["total"] = st.get("total", item.get("total", "0 B"))
                            item["peers"] = st.get("peers", 0)
                            item["time_remaining"] = st.get("timeRemaining", "0s")
                            if st.get("completed"):
                                item["completed"] = True
                                item["status"] = "Completed (Seeding Stopped)"
                                item["priority"] = "Completed"
                            else:
                                is_low = (item.get("priority") == "LOW")
                                item["status"] = "Downloading (Low Priority)" if is_low else "Downloading (Normal Priority)"

                            if item["filename"] in self.bg_downloads:
                                self.bg_downloads[item["filename"]]["stats"] = dict(item)

                        broadcast_message({
                            "type": "torrent_stats_update",
                            "name": item["filename"],
                            "title": item["clean_title"],
                            "speed": item["speed"],
                            "downloaded": item["downloaded"],
                            "total": item["total"],
                            "peers": item["peers"],
                            "progress": item["progress"],
                            "timeRemaining": item["time_remaining"],
                            "status": item["status"],
                            "priority": item["priority"]
                        })
                    except Exception:
                        pass
                else:
                    if line_str:
                        print(f"[QueueBg:{item['clean_title'][:15]}] {line_str}")
            except Exception:
                break

    def prioritize_torrent(self, query):
        """Promotes a torrent to HIGHEST PRIORITY and starts streaming/downloading it."""
        with self.lock:
            if not query:
                return None
            clean_q = query.strip().lower()
            target_item = None
            for item in self.queue:
                if clean_q in item["filename"].lower() or clean_q in item["clean_title"].lower():
                    target_item = item
                    break

            if not target_item:
                t_path = find_torrent_file(query)
                if t_path and os.path.exists(t_path):
                    self.enqueue_torrent(t_path, filename=os.path.basename(t_path), high_priority=True)
                    target_item = self.queue[0]

            if target_item:
                print(f"[Queue] Promoting to HIGHEST PRIORITY: {target_item['clean_title']}")
                target_item["is_paused"] = False
                target_item["priority"] = "HIGHEST"
                return self.start_torrent(target_item["torrent_path"], title=target_item["clean_title"])
            return None

    def set_low_priority(self, query):
        """Sets a torrent to LOW priority so it downloads last."""
        with self.lock:
            if not query:
                return False
            clean_q = query.strip().lower()
            target_item = None
            for item in self.queue:
                if clean_q in item["filename"].lower() or clean_q in item["clean_title"].lower():
                    target_item = item
                    break

            if target_item:
                print(f"[Queue] Demoting to LOW PRIORITY (Downloads Last): {target_item['clean_title']}")
                target_item["priority"] = "LOW"
                target_item["status"] = "Low Priority (Queued Last)"

                # Move to the end of the queue
                if target_item in self.queue:
                    self.queue.remove(target_item)
                    self.queue.append(target_item)

                # If this item was actively downloading in background and other normal items exist, yield immediately
                if self.active_bg_title == target_item["filename"]:
                    other_pending = [q for q in self.queue if not q.get("completed", False) and q["filename"] != target_item["filename"] and q.get("priority") != "LOW"]
                    if other_pending:
                        print(f"[Queue] Yielding active background download for low priority '{target_item['clean_title']}' to let higher priority items run.")
                        self._kill_bg_download()
                return True
            return False

    def set_normal_priority(self, query):
        """Restores a torrent to NORMAL priority."""
        with self.lock:
            if not query:
                return False
            clean_q = query.strip().lower()
            target_item = None
            for item in self.queue:
                if clean_q in item["filename"].lower() or clean_q in item["clean_title"].lower():
                    target_item = item
                    break

            if target_item:
                print(f"[Queue] Restoring to NORMAL PRIORITY: {target_item['clean_title']}")
                target_item["priority"] = "QUEUED"
                target_item["status"] = "Queued in Background"

                # Move before any LOW priority items
                if target_item in self.queue:
                    self.queue.remove(target_item)
                    insert_idx = len(self.queue)
                    for i, q in enumerate(self.queue):
                        if q.get("priority") == "LOW":
                            insert_idx = i
                            break
                    self.queue.insert(insert_idx, target_item)
                return True
            return False

    def pause_torrent(self, query):
        """Pauses a background downloading or queued torrent."""
        with self.lock:
            if not query:
                return False
            clean_q = query.strip().lower()
            target_item = None
            for item in self.queue:
                fn = item.get("filename", "").lower()
                ct = item.get("clean_title", "").lower()
                tp = item.get("torrent_path", "").lower()
                if clean_q in fn or fn in clean_q or clean_q in ct or ct in clean_q or clean_q in tp or tp in clean_q:
                    target_item = item
                    break

            if target_item:
                print(f"[Queue] Pausing download: {target_item['clean_title']}")
                target_item["is_paused"] = True
                target_item["status"] = "Paused"
                target_item["speed"] = "0 B/s (Paused)"
                target_item["upload_speed"] = "0 B/s (Paused)"

                # If actively running in background, stop process
                if self.active_bg_title == target_item["filename"]:
                    self._kill_bg_download()

                # If actively streaming to player
                if self.current_torrent and (clean_q in self.current_torrent.lower() or clean_q in (self.current_title or '').lower()):
                    self.stats["status"] = "Paused"
                    self.stats["speed"] = "0 B/s (Paused)"
                return True
            return False

    def resume_torrent(self, query):
        """Resumes a paused torrent."""
        with self.lock:
            if not query:
                return False
            clean_q = query.strip().lower()
            target_item = None
            for item in self.queue:
                fn = item.get("filename", "").lower()
                ct = item.get("clean_title", "").lower()
                tp = item.get("torrent_path", "").lower()
                if clean_q in fn or fn in clean_q or clean_q in ct or ct in clean_q or clean_q in tp or tp in clean_q:
                    target_item = item
                    break

            if target_item:
                print(f"[Queue] Resuming download: {target_item['clean_title']}")
                target_item["is_paused"] = False
                target_item["status"] = "Queued in Background"
                target_item["speed"] = "0 B/s (Waiting)"
                target_item["retry_count"] = 0
                target_item["last_progress_time"] = time.time()
                return True
            return False

    def remove_from_queue(self, query):
        """Cancels and removes a torrent from queue and stops any associated process."""
        with self.lock:
            if not query:
                return
            clean_q = query.strip().lower()
            stem_q = re.sub(r'\.(torrent|mkv|mp4|avi|mov|webm|ts)$', '', clean_q, flags=re.I).strip()

            # 1. Stop active streaming process if matching
            cur_tor = (self.current_torrent or "").lower()
            cur_tit = (self.current_title or "").lower()
            if (clean_q in cur_tor or cur_tor in clean_q or
                stem_q in cur_tor or cur_tor in stem_q or
                clean_q in cur_tit or cur_tit in clean_q or
                stem_q in cur_tit or cur_tit in stem_q):
                self.stop()

            # 2. Stop active background download process if matching
            bg_tit = (self.active_bg_title or "").lower()
            if (clean_q in bg_tit or bg_tit in clean_q or
                stem_q in bg_tit or bg_tit in stem_q):
                self._kill_bg_download()

            # 3. Remove matching items from queue
            def matches_item(it):
                fn = it.get("filename", "").lower()
                ct = it.get("clean_title", "").lower()
                tp = it.get("torrent_path", "").lower()
                return (clean_q in fn or fn in clean_q or
                        stem_q in fn or fn in stem_q or
                        clean_q in ct or ct in clean_q or
                        stem_q in ct or ct in stem_q or
                        clean_q in tp or tp in clean_q or
                        stem_q in tp or tp in stem_q)

            init_q_len = len(self.queue)
            self.queue = [item for item in self.queue if not matches_item(item)]
            self.bg_downloads = {k: v for k, v in self.bg_downloads.items() if not matches_item({"filename": k, "clean_title": k, "torrent_path": k})}
            return len(self.queue) < init_q_len

    def stop(self):
        """Stops active stream and ports, allowing idle mode to resume in background."""
        if self.process:
            try:
                if sys.platform == 'win32':
                    subprocess.run(["taskkill", "/F", "/T", "/PID", str(self.process.pid)], capture_output=True)
                else:
                    self.process.terminate()
                    try:
                        self.process.wait(timeout=2)
                    except subprocess.TimeoutExpired:
                        self.process.kill()
            except Exception:
                try: self.process.kill()
                except Exception: pass
            self.process = None

        if self.current_torrent:
            for item in self.queue:
                if item["torrent_path"] == self.current_torrent or item["filename"] in self.current_torrent:
                    item["is_active_stream"] = False
                    if not item.get("completed", False):
                        item["priority"] = "QUEUED"
                        item["status"] = "Queued in Background"

        self.current_stream_url = None
        self.current_title = ""
        self.current_torrent = None
        self._kill_port_8889()

    def get_stats(self, query=None):
        with self.lock:
            if query:
                q_clean = query.strip().lower()
                for item in self.queue:
                    if q_clean in item["filename"].lower() or q_clean in item["clean_title"].lower():
                        return {
                            "active": True,
                            "streamUrl": item.get("stream_url", ""),
                            "title": item["clean_title"],
                            "name": item["filename"],
                            "stats": item
                        }
            return {
                "active": bool(self.process is not None or self.current_stream_url),
                "streamUrl": self.current_stream_url,
                "title": self.current_title,
                "name": self.stats.get("name", self.current_title),
                "stats": self.stats
            }

    def get_downloads_dashboard_data(self, req_host=None):
        """
        Returns dynamic dashboard data for Download Management:
        - List of all available movies
        - List of currently downloading movies (with status, progress, speed, completion)
        - System status (idle mode, streaming priority, upload seeding status)
        All retrieved dynamically with zero hardcoded entries.
        """
        with self.lock:
            import urllib.parse
            effective_host = req_host or f"{self.host_ip}:{PORT}"
            effective_ip = effective_host.split(':')[0]

            # 1. Discover all available movies (completed on disk)
            available_movies = []
            seen_names = set()

            # Pre-sync completion status for all items in self.queue against disk
            for q in self.queue:
                if not q.get("completed", False):
                    if is_torrent_fully_downloaded(q.get("torrent_path")) or find_downloaded_video(q.get("filename")):
                        q["completed"] = True
                        q["progress"] = 100
                        q["speed"] = "0 B/s"
                        q["upload_speed"] = "0 B/s (Seeding Stopped)"
                        q["status"] = "Completed (Seeding Stopped)"
                        q["priority"] = "Completed"

            # Build set of titles/filenames that are actively downloading or incomplete in queue
            incomplete_titles = set()
            if self.process and self.current_torrent:
                is_stream_incomplete = (self.stats.get("progress", 0) < 100) and not self.stats.get("completed", False)
                if is_stream_incomplete:
                    incomplete_titles.add(os.path.basename(self.current_torrent).lower())
                    if self.current_title:
                        incomplete_titles.add(self.current_title.lower())
            if self.active_bg_title:
                active_item = next((q for q in self.queue if q["filename"] == self.active_bg_title), None)
                if not active_item or not active_item.get("completed", False):
                    incomplete_titles.add(self.active_bg_title.lower())
            for q in self.queue:
                if not q.get("completed", False):
                    incomplete_titles.add(q["filename"].lower())
                    incomplete_titles.add(q["clean_title"].lower())

            # A. Scan DOWNLOADS_DIR for truly completed media files
            if os.path.exists(DOWNLOADS_DIR):
                for root, dirs, files in os.walk(DOWNLOADS_DIR):
                    for f in files:
                        if f.lower().endswith(('.mkv', '.mp4', '.avi', '.mov', '.webm', '.ts')):
                            fp = os.path.join(root, f)
                            done_marker = fp + '.done'
                            root_done_marker = os.path.join(DOWNLOADS_DIR, f + '.done')
                            parent_done = os.path.join(DOWNLOADS_DIR, os.path.basename(root) + '.done')

                            # Check if active or incomplete in queue
                            is_active_incomplete = False
                            f_clean = clean_media_title(f).lower()
                            f_lower = f.lower()
                            for it in incomplete_titles:
                                if it in f_lower or f_lower in it or it in f_clean or f_clean in it:
                                    is_active_incomplete = True
                                    break

                            if is_active_incomplete:
                                continue

                            is_done = os.path.exists(done_marker) or os.path.exists(root_done_marker) or os.path.exists(parent_done)

                            # If no marker, verify completion with matching torrent metadata
                            if not is_done:
                                t_cand = find_torrent_file(f) or find_torrent_file(os.path.basename(root))
                                if t_cand and is_torrent_fully_downloaded(t_cand):
                                    is_done = True

                            if is_done and f not in seen_names:
                                seen_names.add(f)
                                fsize = os.path.getsize(fp)
                                fmtime = int(os.path.getmtime(fp))
                                details = get_media_details(fp)
                                stream_url = f"http://{effective_host}/files/{urllib.parse.quote(f)}"
                                available_movies.append({
                                    "id": "avail-" + hashlib.md5(f.encode()).hexdigest()[:8],
                                    "name": f,
                                    "clean_title": clean_media_title(f),
                                    "size": fsize,
                                    "size_formatted": format_bytes(fsize),
                                    "mtime": fmtime,
                                    "timestamp": fmtime,
                                    "duration": details.get("duration", 0),
                                    "duration_formatted": details.get("duration_formatted", ""),
                                    "duration_hms": details.get("duration_hms", "--:--:--"),
                                    "thumbnail_url": f"/api/thumbnail?file={urllib.parse.quote(f)}",
                                    "video_codec": details.get("video_codec", "h264"),
                                    "audio_tracks": details.get("audio_tracks", []),
                                    "status": "Completed (Seeding Stopped)",
                                    "progress": 100,
                                    "speed": "0 B/s",
                                    "seeding": "Stopped (0 B/s)",
                                    "completed": True,
                                    "total_episodes": 0,
                                    "episodes": [],
                                    "stream_url": stream_url
                                })

            # B. Scan UPLOADS_DIR for standalone video files
            if os.path.exists(UPLOADS_DIR):
                for f in os.listdir(UPLOADS_DIR):
                    if f.lower().endswith(('.mkv', '.mp4', '.avi', '.mov', '.webm', '.ts')) and f not in seen_names:
                        fp = os.path.join(UPLOADS_DIR, f)
                        if os.path.isfile(fp):
                            seen_names.add(f)
                            fsize = os.path.getsize(fp)
                            fmtime = int(os.path.getmtime(fp))
                            details = get_media_details(fp)
                            stream_url = f"http://{effective_host}/files/{urllib.parse.quote(f)}"
                            available_movies.append({
                                "id": "avail-" + hashlib.md5(f.encode()).hexdigest()[:8],
                                "name": f,
                                "clean_title": clean_media_title(f),
                                "size": fsize,
                                "size_formatted": format_bytes(fsize),
                                "mtime": fmtime,
                                "timestamp": fmtime,
                                "duration": details.get("duration", 0),
                                "duration_formatted": details.get("duration_formatted", ""),
                                "duration_hms": details.get("duration_hms", "--:--:--"),
                                "thumbnail_url": f"/api/thumbnail?file={urllib.parse.quote(f)}",
                                "video_codec": details.get("video_codec", "h264"),
                                "audio_tracks": details.get("audio_tracks", []),
                                "status": "Completed (Direct Server Media)",
                                "progress": 100,
                                "speed": "0 B/s",
                                "seeding": "N/A",
                                "completed": True,
                                "stream_url": stream_url
                            })

            # Default order: newest first (Recent)
            available_movies.sort(key=lambda m: m.get("mtime", 0), reverse=True)

            # 2. Currently downloading & queued movies
            currently_downloading = []

            # If Highest Priority stream is active and still downloading:
            if self.process and self.process.poll() is None and self.current_torrent:
                is_stream_incomplete = (self.stats.get("progress", 0) < 100) and not self.stats.get("completed", False)
                if is_stream_incomplete:
                    c_name = self.current_title or extract_magnet_name(self.current_torrent) or os.path.basename(self.current_torrent)
                    eps = parse_torrent_files(self.current_torrent) if (self.current_torrent and not self.current_torrent.startswith("magnet:")) else []
                    currently_downloading.append({
                        "id": "stream-" + hashlib.md5(c_name.encode()).hexdigest()[:8],
                        "name": c_name,
                        "clean_title": self.current_title or clean_media_title(c_name),
                        "priority": "Highest",
                        "priority_badge": "⚡ Highest Priority (Streaming)",
                        "is_active_stream": True,
                        "status": "Downloading & Streaming (Highest Priority)",
                        "progress": self.stats.get("progress", 0),
                        "speed": self.stats.get("speed", "0 B/s"),
                        "upload_speed": self.stats.get("upload_speed", "0 B/s"),
                        "downloaded": self.stats.get("downloaded", "0 B"),
                        "total": self.stats.get("total", "Calculating..."),
                        "peers": self.stats.get("peers", 0),
                        "time_remaining": self.stats.get("timeRemaining", "Calculating..."),
                        "completed": False,
                        "total_episodes": len(eps),
                        "episodes": eps,
                        "stream_url": self.current_stream_url
                    })

            # Track clean titles already added to currently_downloading to prevent duplicates
            seen_dl_keys = set()
            for dl in currently_downloading:
                t_key = clean_media_title(dl.get("clean_title") or dl.get("name")).lower().strip()
                if t_key:
                    seen_dl_keys.add(t_key)

            # Add items from self.queue (excluding active stream and duplicates)
            for item in self.queue:
                if item.get("completed", False):
                    continue

                # Exclude if this queue item is the currently active stream (already added above)
                if self.process and self.process.poll() is None and self.current_torrent:
                    is_active_match = (
                        item.get("torrent_path") == self.current_torrent or
                        item.get("filename") in self.current_torrent or
                        self.current_torrent in item.get("torrent_path", "") or
                        (self.current_title and (clean_media_title(self.current_title).lower() == clean_media_title(item.get("clean_title", "")).lower()))
                    )
                    if is_active_match:
                        continue

                # Exclude duplicate entries sharing the same clean title
                item_key = clean_media_title(item.get("clean_title") or item.get("filename")).lower().strip()
                if item_key and item_key in seen_dl_keys:
                    continue
                if item_key:
                    seen_dl_keys.add(item_key)

                if is_torrent_fully_downloaded(item.get("torrent_path")) or find_downloaded_video(item.get("filename")):
                    item["completed"] = True
                    item["progress"] = 100
                    item["speed"] = "0 B/s"
                    item["upload_speed"] = "0 B/s (Seeding Stopped)"
                    item["status"] = "Completed (Seeding Stopped)"
                    item["priority"] = "Completed"
                    # Ensure it is added to available_movies if not already seen
                    v_fp = find_downloaded_video(item.get("filename")) or find_downloaded_video(item.get("torrent_path"))
                    if v_fp and os.path.exists(v_fp):
                        v_base = os.path.basename(v_fp)
                        if v_base not in seen_names:
                            seen_names.add(v_base)
                            fsize = os.path.getsize(v_fp)
                            fmtime = int(os.path.getmtime(v_fp))
                            details = get_media_details(v_fp)
                            available_movies.append({
                                "id": "avail-" + hashlib.md5(v_base.encode()).hexdigest()[:8],
                                "name": v_base,
                                "clean_title": clean_media_title(v_base),
                                "size": fsize,
                                "size_formatted": format_bytes(fsize),
                                "mtime": fmtime,
                                "timestamp": fmtime,
                                "duration": details.get("duration", 0),
                                "duration_formatted": details.get("duration_formatted", ""),
                                "duration_hms": details.get("duration_hms", "--:--:--"),
                                "thumbnail_url": f"/api/thumbnail?file={urllib.parse.quote(v_base)}",
                                "video_codec": details.get("video_codec", "h264"),
                                "audio_tracks": details.get("audio_tracks", []),
                                "status": "Completed (Seeding Stopped)",
                                "progress": 100,
                                "speed": "0 B/s",
                                "seeding": "Stopped (0 B/s)",
                                "completed": True,
                                "total_episodes": 0,
                                "episodes": [],
                                "stream_url": f"http://{effective_host}/files/{urllib.parse.quote(v_base)}"
                            })
                    continue

                is_paused = item.get("is_paused", False)
                is_active_bg = bool(self.active_bg_proc and self.active_bg_title == item["filename"])
                is_low_pri = (item.get("priority") == "LOW")
                if is_paused:
                    priority_name = "Paused"
                    priority_badge = "⏸ Paused"
                elif is_low_pri:
                    priority_name = "Low"
                    priority_badge = "💤 Low Priority (Active)" if is_active_bg else "💤 Low Priority (Downloads Last)"
                elif is_active_bg:
                    priority_name = "Normal"
                    priority_badge = "⏳ Normal Priority (Background)"
                else:
                    priority_name = "Queued"
                    priority_badge = "🕒 Queued (Idle Mode)"

                # Compute on-disk downloaded size if queued
                downloaded_str = item.get("downloaded", "0 B")
                total_str = item.get("total", "Calculating...")
                progress_val = item.get("progress", 0)
                if not is_active_bg and progress_val == 0:
                    disk_prog, disk_dl, disk_tot = get_torrent_disk_progress(item["torrent_path"])
                    if disk_prog >= 100:
                        item["completed"] = True
                        item["progress"] = 100
                        t_stem = re.sub(r'\.torrent$', '', item["filename"], flags=re.I).strip()
                        try:
                            with open(os.path.join(DOWNLOADS_DIR, t_stem + '.done'), 'w') as df: df.write('1')
                        except Exception: pass
                        v_fp = find_downloaded_video(item.get("filename")) or find_downloaded_video(item.get("torrent_path"))
                        if v_fp and os.path.exists(v_fp):
                            v_base = os.path.basename(v_fp)
                            if v_base not in seen_names:
                                seen_names.add(v_base)
                                fsize = os.path.getsize(v_fp)
                                fmtime = int(os.path.getmtime(v_fp))
                                details = get_media_details(v_fp)
                                available_movies.append({
                                    "id": "avail-" + hashlib.md5(v_base.encode()).hexdigest()[:8],
                                    "name": v_base,
                                    "clean_title": clean_media_title(v_base),
                                    "size": fsize,
                                    "size_formatted": format_bytes(fsize),
                                    "mtime": fmtime,
                                    "timestamp": fmtime,
                                    "duration": details.get("duration", 0),
                                    "duration_formatted": details.get("duration_formatted", ""),
                                    "duration_hms": details.get("duration_hms", "--:--:--"),
                                    "thumbnail_url": f"/api/thumbnail?file={urllib.parse.quote(v_base)}",
                                    "video_codec": details.get("video_codec", "h264"),
                                    "audio_tracks": details.get("audio_tracks", []),
                                    "status": "Completed (Seeding Stopped)",
                                    "progress": 100,
                                    "speed": "0 B/s",
                                    "seeding": "Stopped (0 B/s)",
                                    "completed": True,
                                    "total_episodes": 0,
                                    "episodes": [],
                                    "stream_url": f"http://{effective_host}/files/{urllib.parse.quote(v_base)}"
                                })
                        continue
                    else:
                        if disk_prog > 0:
                            progress_val = disk_prog
                            item["progress"] = disk_prog
                        if disk_dl > 0:
                            downloaded_str = format_bytes(disk_dl)
                        if disk_tot > 0 and (total_str == "Calculating..." or total_str == "0 B"):
                            total_str = format_bytes(disk_tot)

                item_stream_url = self.current_stream_url if (self.current_torrent and item["filename"] in self.current_torrent) else f"http://{effective_ip}:{TORRENT_STREAM_PORT}/"
                t_path = item.get("torrent_path") or find_torrent_file(item["filename"])
                eps = parse_torrent_files(t_path) if t_path else []
                currently_downloading.append({
                    "id": item["id"],
                    "name": item["filename"],
                    "clean_title": item["clean_title"],
                    "priority": priority_name,
                    "priority_badge": priority_badge,
                    "is_active_stream": False,
                    "is_paused": is_paused,
                    "status": "Paused" if is_paused else item.get("status", "Queued in Background"),
                    "progress": progress_val,
                    "speed": "0 B/s (Paused)" if is_paused else (item.get("speed", "0 B/s") if is_active_bg else "0 B/s (Waiting)"),
                    "upload_speed": "0 B/s (Paused)" if is_paused else (item.get("upload_speed", "0 B/s") if is_active_bg else "0 B/s (Waiting)"),
                    "downloaded": downloaded_str,
                    "total": total_str,
                    "peers": 0 if is_paused else (item.get("peers", 0) if is_active_bg else 0),
                    "time_remaining": "Paused" if is_paused else (item.get("time_remaining", "In Queue") if is_active_bg else "In Queue"),
                    "completed": False,
                    "total_episodes": len(eps),
                    "episodes": eps,
                    "stream_url": item_stream_url
                })

            # Sort currently_downloading: Active stream first, Normal/Queued items next, and Low Priority items always last!
            currently_downloading.sort(key=lambda x: (
                0 if x.get("is_active_stream") else (2 if x.get("priority") == "Low" else 1)
            ))

            # Include in-progress, downloading, and paused video items in available_movies
            # so they appear directly in the video library with their current progress and pause/resume state
            seen_clean_movies = {clean_media_title(m.get("clean_title") or m.get("name")).lower().strip() for m in available_movies}
            for dl in currently_downloading:
                dl_name = dl.get("name", "")
                dl_clean = clean_media_title(dl.get("clean_title") or dl_name).lower().strip()
                if dl_name and dl_name not in seen_names and dl_clean not in seen_clean_movies:
                    seen_names.add(dl_name)
                    if dl_clean:
                        seen_clean_movies.add(dl_clean)
                    dl_mtime = int(time.time())
                    t_cand = find_torrent_file(dl_name)
                    if t_cand and os.path.exists(t_cand):
                        try: dl_mtime = int(os.path.getmtime(t_cand))
                        except Exception: pass

                    is_p = bool(dl.get("is_paused", False))
                    p_val = dl.get("progress", 0)
                    dl_probe_target = dl_name
                    dl_eps = dl.get("episodes") or []
                    dl_surl = dl.get("stream_url", "")
                    if dl_eps:
                        matched_ep = next((e for e in dl_eps if e.get("streamUrl") and e.get("streamUrl") == dl_surl), None)
                        dl_probe_target = (matched_ep or dl_eps[0]).get("name") or dl_name
                    dl_tracks = get_media_audio_tracks(dl_probe_target)
                    available_movies.append({
                        "id": dl.get("id", "dl-" + hashlib.md5(dl_name.encode()).hexdigest()[:8]),
                        "name": dl_name,
                        "clean_title": dl.get("clean_title", clean_media_title(dl_name)),
                        "size": dl.get("size", 0),
                        "size_formatted": dl.get("total") or dl.get("downloaded") or "0 B",
                        "mtime": dl_mtime,
                        "timestamp": dl_mtime,
                        "duration": 0,
                        "duration_formatted": f"Paused ({p_val}%)" if is_p else f"{p_val}% Downloaded",
                        "duration_hms": "--:--:--",
                        "thumbnail_url": f"/api/thumbnail?file={urllib.parse.quote(dl_name)}",
                        "video_codec": "h264",
                        "audio_tracks": dl_tracks,
                        "status": "Paused" if is_p else ("Downloading & Streaming" if dl.get("is_active_stream") else "Downloading"),
                        "progress": p_val,
                        "speed": dl.get("speed", "0 B/s"),
                        "is_paused": is_p,
                        "is_downloading": True,
                        "completed": False,
                        "total_episodes": dl.get("total_episodes", 0),
                        "episodes": dl.get("episodes", []),
                        "stream_url": dl.get("stream_url", "")
                    })

            # Default order: Newest first (Recent by mtime/timestamp)
            available_movies.sort(key=lambda m: m.get("mtime", m.get("timestamp", 0)), reverse=True)

            # System mode calculation
            is_stream_downloading = bool(self.process and self.process.poll() is None and self.stats.get("progress", 0) < 100 and not self.stats.get("completed", False))
            if is_stream_downloading:
                system_mode = "streaming_priority"
                mode_label = "Highest Priority Video Streaming Active"
            elif self.active_bg_proc and self.active_bg_proc.poll() is None:
                system_mode = "background_downloading"
                mode_label = "Idle Mode (Auto-Downloading Background Queue)"
            else:
                system_mode = "idle"
                mode_label = "Idle Mode (Monitoring Queue)"

            active_stream_name = None
            if self.process and self.process.poll() is None and self.current_title:
                if is_stream_downloading:
                    active_stream_name = self.current_title
                else:
                    active_stream_name = f"{self.current_title} (Completed - Playing)"

            is_downloading_any = is_stream_downloading or bool(self.active_bg_proc and self.active_bg_proc.poll() is None)
            seeding_status_text = "Active (Tit-for-Tat Peer Sharing; Seeding Stops at 100%)" if is_downloading_any else "Stopped (Zero Upload - BitTorrent Upload Disabled)"

            return {
                "system_status": {
                    "mode": system_mode,
                    "mode_label": mode_label,
                    "active_stream": active_stream_name,
                    "active_bg_download": self.active_bg_title if (self.active_bg_proc and self.active_bg_proc.poll() is None) else None,
                    "total_available": len(available_movies),
                    "total_downloading": len(currently_downloading),
                    "seeding_status": seeding_status_text,
                    "api_endpoint": f"http://{effective_host}/api/downloads",
                    "host_ip": effective_ip,
                    "port": PORT
                },
                "available_movies": available_movies,
                "available_videos": available_movies,
                "currently_downloading": currently_downloading,
                "currently_downloading_videos": currently_downloading
            }

TORRENT_MANAGER = TorrentStreamManager(host_ip=HOST_IP)

# Active clients
WS_CLIENTS_LOCK = threading.Lock()
WS_CLIENTS = []       # list of raw socket objects
SSE_SUBSCRIBERS = []  # list of SSE queues

WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

def send_ws_frame(sock, text_payload):
    """Encodes and sends an unmasked RFC 6455 text frame to a WebSocket client."""
    try:
        data = text_payload.encode('utf-8')
        length = len(data)
        if length <= 125:
            header = bytes([0x81, length])
        elif length <= 65535:
            header = struct.pack('!BBH', 0x81, 126, length)
        else:
            header = struct.pack('!BBQ', 0x81, 127, length)
        sock.sendall(header + data)
        return True
    except Exception as e:
        return False

def broadcast_message(msg_dict):
    """Broadcasts a JSON message to all connected TV apps (both WebSocket & SSE)."""
    payload_str = json.dumps(msg_dict)
    
    # 1. Broadcast to WebSockets
    dead_socks = []
    with WS_CLIENTS_LOCK:
        for sock in WS_CLIENTS:
            if not send_ws_frame(sock, payload_str):
                dead_socks.append(sock)
        for ds in dead_socks:
            if ds in WS_CLIENTS:
                WS_CLIENTS.remove(ds)
                
    # 2. Broadcast to SSE
    for sub in list(SSE_SUBSCRIBERS):
        try:
            sub.append(msg_dict)
        except Exception:
            pass

class ThreadedHTTPServer(ThreadingMixIn, HTTPServer):
    daemon_threads = True

class FileHubRequestHandler(BaseHTTPRequestHandler):
    def end_headers(self):
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Access-Control-Allow-Methods', 'GET, POST, OPTIONS')
        self.send_header('Access-Control-Allow-Headers', 'Content-Type, Range')
        super().end_headers()

    def do_OPTIONS(self):
        self.send_response(200)
        self.end_headers()

    def parse_byte_range(self, range_header, file_size):
        """Parse RFC 7233 Range header into (start, end, length). Returns None if invalid/unspecified."""
        if not range_header:
            return None
        r = range_header.strip()
        if r.startswith('bytes='):
            r = r[6:].strip()
        
        # Suffix range, e.g. bytes=-65536 (last 64KB, critical for MKV SeekHead/Cues)
        if r.startswith('-'):
            try:
                suffix_len = int(r[1:].strip())
                if suffix_len <= 0:
                    return None
                start = max(0, file_size - suffix_len)
                end = file_size - 1
                return (start, end, end - start + 1)
            except ValueError:
                return None
        
        # Standard range: bytes=start-end or bytes=start-
        if '-' in r:
            parts = r.split('-', 1)
            try:
                start = int(parts[0].strip()) if parts[0].strip() else 0
                end = int(parts[1].strip()) if parts[1].strip() else file_size - 1
            except ValueError:
                return None
            
            if start < 0 or start >= file_size or start > end:
                return False # 416 Not Satisfiable
            end = min(end, file_size - 1)
            return (start, end, end - start + 1)
        return None

    def do_HEAD(self):
        path = self.path.split('?')[0]
        norm_path = path.rstrip('/') if path != '/' else '/'

        if norm_path in ('/', '/index.html', '/sender', '/dashboard', '/downloads', '/downloads.html', '/dashboard.html'):
            self.send_response(200)
            self.send_header('Content-Type', 'text/html; charset=utf-8')
            self.end_headers()
            return

        if path.startswith('/files/') or path.startswith('/stream/') or (path.startswith('/downloads/') and len(path.strip('/')) > len('downloads')):
            import urllib.parse
            filename = urllib.parse.unquote(path.split('/', 2)[-1])
            filepath = find_media_file(filename)
            if filepath and os.path.exists(filepath) and os.path.isfile(filepath):
                if filepath.lower().endswith('.mkv'):
                    ensure_mkv_cues(filepath)
                file_size = os.path.getsize(filepath)
                content_type = get_mime_type(filepath)
                range_header = self.headers.get('Range')
                parsed_range = self.parse_byte_range(range_header, file_size)

                if parsed_range is False:
                    self.send_response(416, 'Range Not Satisfiable')
                    self.send_header('Content-Range', f'bytes */{file_size}')
                    self.end_headers()
                    return

                if parsed_range:
                    start, end, length = parsed_range
                    self.send_response(206, 'Partial Content')
                    self.send_header('Content-Type', content_type)
                    self.send_header('Content-Range', f'bytes {start}-{end}/{file_size}')
                    self.send_header('Content-Length', str(length))
                else:
                    self.send_response(200)
                    self.send_header('Content-Type', content_type)
                    self.send_header('Content-Length', str(file_size))

                self.send_header('Accept-Ranges', 'bytes')
                self.send_header('transferMode.dlna.org', 'Streaming')
                # DLNA.ORG_OP=11 explicitly enables BOTH time-seek and byte-range seek for Samsung TV AVPlay!
                self.send_header('contentFeatures.dlna.org', 'DLNA.ORG_OP=11;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000')
                self.end_headers()
                return
            else:
                self.send_error(404, f'File not found: {filename}')
                return
        self.send_response(200)
        self.end_headers()

    def do_GET(self):
        import urllib.parse
        path = self.path.split('?')[0]
        norm_path = path.rstrip('/') if path != '/' else '/'

        # 1. WebSocket Upgrade for TV App
        if path == '/ws':
            upgrade_hdr = self.headers.get('Upgrade', '').lower()
            if 'websocket' in upgrade_hdr:
                self.handle_websocket()
                return
            else:
                self.send_error(400, 'Expected WebSocket Upgrade')
                return

        # 2. Web Sender UI
        if norm_path in ('/', '/index.html', '/sender'):
            sender_file = os.path.join(PUBLIC_DIR, 'sender.html')
            if os.path.exists(sender_file):
                self.send_response(200)
                self.send_header('Content-Type', 'text/html; charset=utf-8')
                self.send_header('Cache-Control', 'no-cache, no-store, must-revalidate')
                with open(sender_file, 'rb') as f:
                    content = f.read()
                self.send_header('Content-Length', str(len(content)))
                self.end_headers()
                self.wfile.write(content)
            else:
                self.send_error(404, 'sender.html not found')
            return

        # 2.1. Download Management Dashboard UI (for Mobile & PC Browser)
        elif norm_path in ('/dashboard', '/downloads', '/downloads.html', '/dashboard.html', '/player', '/movies'):
            dash_file = os.path.join(PUBLIC_DIR, 'dashboard.html')
            if os.path.exists(dash_file):
                self.send_response(200)
                self.send_header('Content-Type', 'text/html; charset=utf-8')
                self.send_header('Cache-Control', 'no-cache, no-store, must-revalidate')
                self.send_header('Cache-Control', 'no-cache, no-store, must-revalidate')
                with open(dash_file, 'rb') as f:
                    content = f.read()
                self.send_header('Content-Length', str(len(content)))
                self.end_headers()
                self.wfile.write(content)
            else:
                self.send_error(404, 'dashboard.html not found')
            return

        # 2.2. Direct App Installer (.apk / .wgt package downloads)
        elif norm_path in ('/api/packages',):
            from datetime import datetime
            import zipfile

            root_dir = os.path.dirname(BASE_DIR)

            def _read_pkg_version(pkg_id, found_path, default_ver):
                try:
                    if pkg_id == 'android_tv':
                        g = os.path.join(root_dir, 'android', 'tv', 'build.gradle.kts')
                        if os.path.isfile(g):
                            with open(g, 'r', encoding='utf-8', errors='ignore') as f:
                                m = re.search(r'versionName\s*=\s*"([^"]+)"', f.read())
                                if m:
                                    return m.group(1)
                    elif pkg_id == 'android_phone':
                        g = os.path.join(root_dir, 'android', 'phone', 'build.gradle.kts')
                        if os.path.isfile(g):
                            with open(g, 'r', encoding='utf-8', errors='ignore') as f:
                                m = re.search(r'versionName\s*=\s*"([^"]+)"', f.read())
                                if m:
                                    return m.group(1)
                    elif pkg_id == 'samsung_tv':
                        if found_path and os.path.isfile(found_path):
                            with zipfile.ZipFile(found_path, 'r') as zf:
                                if 'config.xml' in zf.namelist():
                                    cfg = zf.read('config.xml').decode('utf-8', errors='ignore')
                                    m = re.search(r'<widget[^>]*\bversion\s*=\s*"([^"]+)"', cfg)
                                    if m:
                                        return m.group(1)
                        cfg_file = os.path.join(root_dir, 'app', 'config.xml')
                        if os.path.isfile(cfg_file):
                            with open(cfg_file, 'r', encoding='utf-8', errors='ignore') as f:
                                m = re.search(r'<widget[^>]*\bversion\s*=\s*"([^"]+)"', f.read())
                                if m:
                                    return m.group(1)
                except Exception:
                    pass
                return default_ver

            pkg_defs = [
                {
                    'id': 'android_tv',
                    'name': 'Android TV',
                    'version': '1.1.6',
                    'subtitle': 'Google TV / Android TV Box / RPi4',
                    'filename': 'LinkPlay-AndroidTV.apk',
                    'downloadUrl': '/LinkPlayTV.apk',
                    'candidates': [
                        os.path.join(root_dir, 'android', 'tv', 'build', 'outputs', 'apk', 'standard', 'debug', 'tv-standard-debug.apk'),
                        os.path.join(root_dir, 'android', 'tv', 'build', 'outputs', 'apk', 'debug', 'tv-debug.apk'),
                        os.path.join(PUBLIC_DIR, 'LinkPlayTV.apk'),
                    ],
                },
                {
                    'id': 'android_tv_tailscale',
                    'name': 'Android TV (Tailscale)',
                    'version': '1.1.6-tailscale',
                    'subtitle': 'Built-in Tailscale VPN • Remote Access',
                    'filename': 'LinkPlay-AndroidTV-Tailscale.apk',
                    'downloadUrl': '/LinkPlayTV-Tailscale.apk',
                    'candidates': [
                        os.path.join(root_dir, 'android', 'tv', 'build', 'outputs', 'apk', 'tailscale', 'release', 'tv-tailscale-release.apk'),
                        os.path.join(root_dir, 'android', 'tv', 'build', 'outputs', 'apk', 'tailscale', 'debug', 'tv-tailscale-debug.apk'),
                        os.path.join(PUBLIC_DIR, 'LinkPlayTV-Tailscale.apk'),
                    ],
                },
                {
                    'id': 'android_phone',
                    'name': 'Android Phone',
                    'version': '1.1.6',
                    'subtitle': 'Mobile App + Companion Sender',
                    'filename': 'LinkPlay-Phone.apk',
                    'downloadUrl': '/LinkPlay.apk',
                    'candidates': [
                        os.path.join(PUBLIC_DIR, 'LinkPlay.apk'),
                        os.path.join(root_dir, 'android', 'phone', 'build', 'outputs', 'apk', 'standard', 'debug', 'phone-standard-debug.apk'),
                        os.path.join(root_dir, 'android', 'phone', 'build', 'outputs', 'apk', 'debug', 'phone-debug.apk'),
                    ],
                },
                {
                    'id': 'android_phone_tailscale',
                    'name': 'Android Phone (Tailscale)',
                    'version': '1.1.6-tailscale',
                    'subtitle': 'Built-in Tailscale VPN • Remote Access',
                    'filename': 'LinkPlay-Phone-Tailscale.apk',
                    'downloadUrl': '/LinkPlay-Tailscale.apk',
                    'candidates': [
                        os.path.join(root_dir, 'android', 'phone', 'build', 'outputs', 'apk', 'tailscale', 'release', 'phone-tailscale-release.apk'),
                        os.path.join(PUBLIC_DIR, 'LinkPlay-Tailscale.apk'),
                    ],
                },
                {
                    'id': 'samsung_tv',
                    'name': 'Samsung TV',
                    'version': '1.1.9',
                    'subtitle': 'Tizen OS Package (.wgt)',
                    'filename': 'LinkPlay-SamsungTV.wgt',
                    'downloadUrl': '/TVFileHub.wgt',
                    'candidates': [
                        os.path.join(root_dir, 'build', 'TVFileHub.wgt'),
                        os.path.join(PUBLIC_DIR, 'TVFileHub.wgt'),
                    ],
                },
            ]
            pkgs = []
            for p in pkg_defs:
                found = next((c for c in p['candidates'] if os.path.exists(c) and os.path.isfile(c)), None)
                sz = os.path.getsize(found) if found else 0
                mtime = os.path.getmtime(found) if found else 0
                version = _read_pkg_version(p['id'], found, p['version'])
                modified_fmt = datetime.fromtimestamp(mtime).strftime('%d %b %Y, %I:%M %p') if mtime > 0 else ''
                pkgs.append({
                    'id': p['id'],
                    'name': p['name'],
                    'version': version,
                    'subtitle': p['subtitle'],
                    'filename': p['filename'],
                    'downloadUrl': p['downloadUrl'],
                    'available': bool(found),
                    'sizeBytes': sz,
                    'sizeFormatted': f"{sz / (1024 * 1024):.1f} MB" if sz > 0 else "Unavailable",
                    'modifiedTimestamp': int(mtime * 1000) if mtime > 0 else 0,
                    'modifiedFormatted': modified_fmt,
                })
            payload = json.dumps({'packages': pkgs}).encode('utf-8')
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(payload)))
            self.send_header('Cache-Control', 'no-cache')
            self.send_header('Access-Control-Allow-Origin', '*')
            self.end_headers()
            self.wfile.write(payload)
            return

        elif norm_path in ('/LinkPlay.apk', '/TVFileHub.apk', '/linkplay.apk', '/tvfilehub.apk', '/app.apk', '/LinkPlayAuto.apk', '/linkplayauto.apk', '/LinkPlayTV.apk', '/linkplaytv.apk', '/TVFileHub.wgt', '/tvfilehub.wgt', '/LinkPlay.wgt', '/linkplay.wgt') or norm_path.lower().endswith('.apk') or norm_path.lower().endswith('.wgt'):
            apk_filename = os.path.basename(norm_path)
            lower_name = apk_filename.lower()
            root_dir = os.path.dirname(BASE_DIR)
            cands = [
                os.path.join(PUBLIC_DIR, apk_filename),
                os.path.join(BASE_DIR, apk_filename),
            ]
            if lower_name.endswith('.wgt'):
                cands.extend([
                    os.path.join(root_dir, 'build', 'TVFileHub.wgt'),
                    os.path.join(PUBLIC_DIR, 'TVFileHub.wgt'),
                    os.path.join(BASE_DIR, 'TVFileHub.wgt'),
                ])
                mime_type = 'application/octet-stream'
                out_override = 'LinkPlay-SamsungTV.wgt'
            elif 'tailscale' in lower_name and ('phone' in lower_name or lower_name == 'linkplay-tailscale.apk'):
                cands.extend([
                    os.path.join(root_dir, 'android', 'phone', 'build', 'outputs', 'apk', 'tailscale', 'release', 'phone-tailscale-release.apk'),
                    os.path.join(PUBLIC_DIR, 'LinkPlay-Tailscale.apk'),
                ])
                mime_type = 'application/vnd.android.package-archive'
                out_override = 'LinkPlay-Phone-Tailscale.apk'
            elif 'tailscale' in lower_name:
                cands.extend([
                    os.path.join(root_dir, 'android', 'tv', 'build', 'outputs', 'apk', 'tailscale', 'release', 'tv-tailscale-release.apk'),
                    os.path.join(root_dir, 'android', 'tv', 'build', 'outputs', 'apk', 'tailscale', 'debug', 'tv-tailscale-debug.apk'),
                    os.path.join(PUBLIC_DIR, 'LinkPlayTV-Tailscale.apk'),
                ])
                mime_type = 'application/vnd.android.package-archive'
                out_override = 'LinkPlay-AndroidTV-Tailscale.apk'
            elif 'tv' in lower_name and 'tvfilehub' not in lower_name:
                cands.extend([
                    os.path.join(root_dir, 'android', 'tv', 'build', 'outputs', 'apk', 'standard', 'debug', 'tv-standard-debug.apk'),
                    os.path.join(root_dir, 'android', 'tv', 'build', 'outputs', 'apk', 'debug', 'tv-debug.apk'),
                    os.path.join(PUBLIC_DIR, 'LinkPlayTV.apk'),
                ])
                mime_type = 'application/vnd.android.package-archive'
                out_override = 'LinkPlay-AndroidTV.apk'
            elif 'auto' in lower_name:
                cands.append(os.path.join(PUBLIC_DIR, 'LinkPlayAuto.apk'))
                cands.append(os.path.join(BASE_DIR, 'LinkPlayAuto.apk'))
                mime_type = 'application/vnd.android.package-archive'
                out_override = None
            else:
                cands.extend([
                    os.path.join(PUBLIC_DIR, 'LinkPlay.apk'),
                    os.path.join(root_dir, 'android', 'phone', 'build', 'outputs', 'apk', 'debug', 'phone-debug.apk'),
                    os.path.join(PUBLIC_DIR, 'TVFileHub.apk'),
                    os.path.join(BASE_DIR, 'LinkPlay.apk'),
                    os.path.join(BASE_DIR, 'TVFileHub.apk'),
                    os.path.join(PUBLIC_DIR, 'app.apk')
                ])
                mime_type = 'application/vnd.android.package-archive'
                out_override = None
            found_apk = next((c for c in cands if os.path.exists(c) and os.path.isfile(c)), None)
            if found_apk:
                file_size = os.path.getsize(found_apk)
                out_name = out_override or os.path.basename(found_apk)
                self.send_response(200)
                self.send_header('Content-Type', mime_type)
                self.send_header('Content-Disposition', f'attachment; filename="{out_name}"')
                self.send_header('Content-Length', str(file_size))
                self.send_header('Cache-Control', 'no-cache')
                self.send_header('Access-Control-Allow-Origin', '*')
                self.end_headers()
                with open(found_apk, 'rb') as f:
                    while chunk := f.read(64 * 1024):
                        self.wfile.write(chunk)
                return
            else:
                self.send_error(404, f'{apk_filename} not found on server')
                return

        # 2.25. Video Thumbnail API (JPEG Image Generation & Cache)
        elif norm_path == '/api/thumbnail' or norm_path.startswith('/api/thumbnail'):
            query = urllib.parse.urlparse(self.path).query
            params = urllib.parse.parse_qs(query)
            filename = params.get('file', [''])[0]
            if not filename:
                self.send_error(400, "Missing file parameter")
                return

            filepath = find_media_file(filename)
            if not filepath or not os.path.exists(filepath):
                self.send_error(404, "File not found")
                return

            thumb_path = get_video_thumbnail(filepath)
            if thumb_path and os.path.exists(thumb_path):
                self.send_response(200)
                self.send_header('Content-Type', 'image/jpeg')
                self.send_header('Cache-Control', 'public, max-age=86400')
                self.send_header('Content-Length', str(os.path.getsize(thumb_path)))
                self.send_header('Access-Control-Allow-Origin', '*')
                self.end_headers()
                with open(thumb_path, 'rb') as f:
                    shutil.copyfileobj(f, self.wfile)
                return
            else:
                self.send_error(404, "Thumbnail not available")
                return

        # 2.3. Static Assets from PUBLIC_DIR (e.g. icon.png, styles, images)
        elif os.path.exists(os.path.join(PUBLIC_DIR, os.path.basename(norm_path))) and os.path.isfile(os.path.join(PUBLIC_DIR, os.path.basename(norm_path))):
            target_file = os.path.join(PUBLIC_DIR, os.path.basename(norm_path))
            mime = get_mime_type(target_file)
            size = os.path.getsize(target_file)
            self.send_response(200)
            self.send_header('Content-Type', mime)
            self.send_header('Content-Length', str(size))
            self.send_header('Access-Control-Allow-Origin', '*')
            self.end_headers()
            with open(target_file, 'rb') as f:
                while chunk := f.read(64 * 1024):
                    self.wfile.write(chunk)
            return

        elif norm_path in ('/storage_target', '/api/storage/target', '/api/storage_target'):
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Access-Control-Allow-Origin', '*')
            self.end_headers()
            self.wfile.write(json.dumps({'target': CURRENT_STORAGE_TARGET}).encode('utf-8'))
            return

        # Modern Safari & Multi-Audio MP4 remux stream endpoint
        elif norm_path in ('/api/stream_video', '/stream_video'):
            import urllib.parse
            raw_query = self.path.split('?', 1)[1] if '?' in self.path else ''
            qs = urllib.parse.parse_qs(raw_query)
            raw_file = qs.get('file', [''])[0]
            filename = urllib.parse.unquote(raw_file).strip()
            filepath = find_media_file(filename)
            if not filepath or not os.path.exists(filepath):
                self.send_error(404, f'Media file not found: {filename}')
                return

            try:
                audio_idx = int(qs.get('audio', ['0'])[0])
            except Exception:
                audio_idx = 0

            try:
                start_sec = max(0.0, float(qs.get('start', ['0'])[0]))
            except Exception:
                start_sec = 0.0

            details = get_media_details(filepath)
            tracks = details.get("audio_tracks", [])
            vcodec = details.get("video_codec", "h264")

            chosen_track = None
            if tracks and 0 <= audio_idx < len(tracks):
                chosen_track = tracks[audio_idx]

            audio_map = f"0:{chosen_track['stream_idx']}" if (chosen_track and 'stream_idx' in chosen_track) else f"0:a:{audio_idx}"
            chosen_codec = (chosen_track.get('codec') if chosen_track else 'aac') or 'aac'

            if chosen_codec == 'aac':
                audio_args = ['-c:a', 'copy']
            else:
                audio_args = ['-c:a', 'aac', '-ac', '2', '-b:a', '192k']

            v_tag = ['-tag:v', 'hvc1'] if vcodec == 'hevc' else []

            cmd = ['ffmpeg', '-hide_banner', '-loglevel', 'error']
            if start_sec > 0:
                cmd += ['-ss', str(start_sec)]
            cmd += ['-i', filepath]
            cmd += ['-map', '0:v:0', '-map', audio_map]
            cmd += ['-c:v', 'copy'] + v_tag + audio_args
            cmd += [
                '-movflags', 'frag_keyframe+empty_moov+default_base_moof',
                '-f', 'mp4',
                'pipe:1'
            ]

            details = get_media_details(filepath)
            total_duration = details.get("duration", 0)
            print(f"[StreamVideo] Streaming '{os.path.basename(filepath)}' track={audio_idx} ({chosen_codec}) start={start_sec}s (total={total_duration}s)")
            self.send_response(200)
            self.send_header('Content-Type', 'video/mp4')
            self.send_header('Accept-Ranges', 'none')
            self.send_header('Cache-Control', 'no-cache, no-store, must-revalidate')
            self.send_header('Access-Control-Allow-Origin', '*')
            self.send_header('X-Content-Type-Options', 'nosniff')
            if total_duration > 0:
                self.send_header('X-Duration-Seconds', str(int(total_duration)))
                self.send_header('X-Duration-Formatted', str(details.get("duration_formatted", "")))
                self.send_header('X-Duration-HMS', str(details.get("duration_hms", "")))
            self.end_headers()

            proc = None
            try:
                proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
                while True:
                    chunk = proc.stdout.read(64 * 1024)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
            except (BrokenPipeError, ConnectionResetError):
                pass
            except Exception as e:
                print(f"[StreamVideo] Pipe error: {e}")
            finally:
                if proc:
                    try:
                        proc.stdout.close()
                    except Exception: pass
                    try:
                        proc.terminate()
                        proc.wait(timeout=0.5)
                    except Exception:
                        try: proc.kill()
                        except Exception: pass
            return

        # 3. Static Files & Streaming Downloads
        elif path.startswith('/files/') or path.startswith('/stream/') or (path.startswith('/downloads/') and len(path.strip('/')) > len('downloads')):
            import urllib.parse
            filename = urllib.parse.unquote(path.split('/', 2)[-1])
            filepath = find_media_file(filename)
            if filepath and os.path.exists(filepath) and os.path.isfile(filepath):
                if filepath.lower().endswith('.mkv'):
                    ensure_mkv_cues(filepath)
                file_size = os.path.getsize(filepath)
                range_header = self.headers.get('Range')
                content_type = get_mime_type(filepath)
                parsed_range = self.parse_byte_range(range_header, file_size)

                if parsed_range is False:
                    self.send_response(416, 'Range Not Satisfiable')
                    self.send_header('Content-Range', f'bytes */{file_size}')
                    self.end_headers()
                    return

                if parsed_range:
                    start, end, length = parsed_range
                    print(f"[HTTP Stream] Range seek '{os.path.basename(filepath)}': bytes={start}-{end}/{file_size} ({length} bytes)")
                    sys.stdout.flush()

                    self.send_response(206, 'Partial Content')
                    self.send_header('Content-Type', content_type)
                    self.send_header('Content-Range', f'bytes {start}-{end}/{file_size}')
                    self.send_header('Content-Length', str(length))
                    self.send_header('Accept-Ranges', 'bytes')
                    self.send_header('transferMode.dlna.org', 'Streaming')
                    self.send_header('contentFeatures.dlna.org', 'DLNA.ORG_OP=11;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000')
                    self.end_headers()

                    with open(filepath, 'rb') as f:
                        f.seek(start)
                        remaining = length
                        try:
                            while remaining > 0:
                                chunk = f.read(min(remaining, 128 * 1024))
                                if not chunk: break
                                self.wfile.write(chunk)
                                remaining -= len(chunk)
                        except (BrokenPipeError, ConnectionResetError):
                            pass
                else:
                    print(f"[HTTP Stream] Initial stream '{os.path.basename(filepath)}': {file_size} bytes")
                    sys.stdout.flush()
                    self.send_response(200)
                    self.send_header('Content-Type', content_type)
                    self.send_header('Content-Disposition', f'inline; filename="{os.path.basename(filepath)}"')
                    self.send_header('Content-Length', str(file_size))
                    self.send_header('Accept-Ranges', 'bytes')
                    self.send_header('transferMode.dlna.org', 'Streaming')
                    self.send_header('contentFeatures.dlna.org', 'DLNA.ORG_OP=11;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000')
                    self.end_headers()
                    with open(filepath, 'rb') as f:
                        try:
                            while chunk := f.read(128 * 1024):
                                self.wfile.write(chunk)
                        except (BrokenPipeError, ConnectionResetError):
                            pass
            else:
                self.send_error(404, f'File not found: {filename}')
            return

        # 4. Health Check / Status
        elif path == '/status':
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            data = json.dumps({'status': 'online', 'service': 'Samsung TV File Hub'}).encode('utf-8')
            self.wfile.write(data)
            return

        # 4.5. Download Management Dashboard API
        # Dynamic API for Download Dashboard: available movies, downloading movies, status, progress, speed, completion
        elif norm_path in ('/api/downloads', '/api/queue'):
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Cache-Control', 'no-cache, no-store, must-revalidate')
            self.end_headers()
            dashboard_data = TORRENT_MANAGER.get_downloads_dashboard_data(req_host=self.headers.get('Host'))
            self.wfile.write(json.dumps(dashboard_data).encode('utf-8'))
            return

        elif norm_path in ('/api/prioritize', '/prioritize'):
            import urllib.parse
            qs = urllib.parse.parse_qs(self.path.split('?', 1)[1] if '?' in self.path else '')
            fnames = qs.get('file', [])
            target = fnames[0] if fnames else ''
            stream_url = TORRENT_MANAGER.prioritize_torrent(target)
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps({'status': 'prioritized', 'streamUrl': stream_url, 'file': target}).encode('utf-8'))
            return

        elif norm_path in ('/api/low_priority', '/low_priority', '/api/deprioritize', '/deprioritize'):
            import urllib.parse
            qs = urllib.parse.parse_qs(self.path.split('?', 1)[1] if '?' in self.path else '')
            fnames = qs.get('file', [])
            target = fnames[0] if fnames else ''
            success = TORRENT_MANAGER.set_low_priority(target)
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps({'status': 'low_priority_set', 'success': success, 'file': target}).encode('utf-8'))
            return

        elif norm_path in ('/api/normal_priority', '/normal_priority'):
            import urllib.parse
            qs = urllib.parse.parse_qs(self.path.split('?', 1)[1] if '?' in self.path else '')
            fnames = qs.get('file', [])
            target = fnames[0] if fnames else ''
            success = TORRENT_MANAGER.set_normal_priority(target)
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps({'status': 'normal_priority_set', 'success': success, 'file': target}).encode('utf-8'))
            return

        elif norm_path in ('/api/pause_torrent', '/pause_torrent'):
            import urllib.parse
            qs = urllib.parse.parse_qs(self.path.split('?', 1)[1] if '?' in self.path else '')
            fnames = qs.get('file', [])
            target = fnames[0] if fnames else ''
            success = TORRENT_MANAGER.pause_torrent(target)
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps({'status': 'paused' if success else 'failed', 'file': target, 'is_paused': True, 'success': success}).encode('utf-8'))
            return

        elif norm_path in ('/api/resume_torrent', '/resume_torrent'):
            import urllib.parse
            qs = urllib.parse.parse_qs(self.path.split('?', 1)[1] if '?' in self.path else '')
            fnames = qs.get('file', [])
            target = fnames[0] if fnames else ''
            success = TORRENT_MANAGER.resume_torrent(target)
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps({'status': 'resumed' if success else 'failed', 'file': target, 'is_paused': False, 'success': success}).encode('utf-8'))
            return

        elif norm_path in ('/api/torrent/cancel', '/api/cancel_torrent', '/cancel_torrent'):
            import urllib.parse
            qs = urllib.parse.parse_qs(self.path.split('?', 1)[1] if '?' in self.path else '')
            fnames = qs.get('file', [])
            target = fnames[0] if fnames else ''
            success = False
            if target:
                success, _ = delete_media_and_artifacts(target)
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps({'status': 'cancelled' if success else 'failed', 'file': target, 'success': success}).encode('utf-8'))
            return

        # 5. Live BitTorrent Streaming Engine APIs (Video Player Integration)
        elif path == '/start_torrent':
            import urllib.parse
            raw_query = self.path.split('?', 1)[1] if '?' in self.path else ''
            qs = urllib.parse.parse_qs(raw_query)
            fnames = qs.get('file', [])
            magnets = qs.get('magnet', [])
            download_only = 'downloadonly=true' in raw_query.lower()

            # Handle unencoded '&' in filename parameter
            if 'file=' in raw_query:
                file_part = raw_query.split('file=', 1)[1]
                file_part = re.split(r'&(?:magnet|downloadOnly|downloadonly|fileIdx|file_idx|episode)=', file_part, flags=re.I)[0]
                unquoted = urllib.parse.unquote(file_part).strip()
                if unquoted:
                    fnames = [unquoted]

            file_idx_str = qs.get('fileIdx', qs.get('file_idx', [None]))[0]
            file_idx = int(file_idx_str) if (file_idx_str is not None and str(file_idx_str).isdigit()) else None
            episode_param = qs.get('episode', [None])[0]

            if fnames:
                fname = os.path.basename(fnames[0]).strip()
                print(f"[TorrentEngine] /start_torrent requested for: {fname} (downloadOnly={download_only}, file_idx={file_idx}, ep={episode_param})")
                sys.stdout.flush()

                # Check if specific episode is already on disk
                if episode_param:
                    ep_clean = os.path.basename(episode_param)
                    ep_path = find_media_file(ep_clean)
                    ep_has_m = bool(ep_path and (os.path.exists(ep_path + '.done') or os.path.exists(os.path.join(DOWNLOADS_DIR, ep_clean + '.done')) or ep_path.startswith(UPLOADS_DIR)))
                    if ep_path and os.path.exists(ep_path) and ep_has_m:
                        import urllib.parse
                        direct_url = f"http://{TORRENT_MANAGER.host_ip}:{PORT}/files/{urllib.parse.quote(os.path.basename(ep_path))}"
                        print(f"[TorrentEngine] Episode '{ep_clean}' directly served from disk: {direct_url}")
                        self.send_response(200)
                        self.send_header('Content-Type', 'application/json')
                        self.end_headers()
                        self.wfile.write(json.dumps({'status': 'started', 'streamUrl': direct_url, 'filename': ep_clean, 'isDownloaded': True}).encode('utf-8'))
                        return

                # 1. Check if video is already downloaded in DOWNLOADS_DIR for this specific title
                media_path = find_downloaded_video(fname)
                if media_path and not media_path.lower().endswith('.torrent'):
                    if download_only:
                        print(f"[TorrentEngine] (Background) File is ALREADY downloaded: {os.path.basename(media_path)}")
                        self.send_response(200)
                        self.send_header('Content-Type', 'application/json')
                        self.end_headers()
                        self.wfile.write(json.dumps({'status': 'already_downloaded', 'filename': os.path.basename(media_path), 'downloadOnly': True, 'isDownloaded': True}).encode('utf-8'))
                        return
                    stream_url = TORRENT_MANAGER.start_torrent(media_path, title=os.path.basename(media_path), file_idx=file_idx)
                    self.send_response(200)
                    self.send_header('Content-Type', 'application/json')
                    self.end_headers()
                    self.wfile.write(json.dumps({'status': 'started', 'streamUrl': stream_url, 'filename': os.path.basename(media_path), 'isDownloaded': True}).encode('utf-8'))
                    return

                # 2. Check for matching torrent file in UPLOADS_DIR
                torrent_path = find_torrent_file(fname)
                if torrent_path and os.path.exists(torrent_path):
                    matched_name = os.path.basename(torrent_path)
                    print(f"[TorrentEngine] Matched torrent file: {matched_name}")
                    sys.stdout.flush()

                    if download_only:
                        print(f"[TorrentEngine] Starting background sequential download (running stream uninterrupted): {matched_name}")
                        sys.stdout.flush()
                        TORRENT_MANAGER.start_background_download(torrent_path, title=matched_name)
                        self.send_response(200)
                        self.send_header('Content-Type', 'application/json')
                        self.end_headers()
                        self.wfile.write(json.dumps({'status': 'background_started', 'filename': matched_name, 'downloadOnly': True}).encode('utf-8'))
                        return

                    stream_url = TORRENT_MANAGER.start_torrent(torrent_path, title=matched_name, file_idx=file_idx)
                    self.send_response(200)
                    self.send_header('Content-Type', 'application/json')
                    self.end_headers()
                    self.wfile.write(json.dumps({'status': 'started', 'streamUrl': stream_url, 'filename': matched_name, 'fileIdx': file_idx}).encode('utf-8'))
                    return
                else:
                    print(f"[TorrentEngine] ERROR: No matching torrent found for '{fname}' in uploads")
                    sys.stdout.flush()
                    self.send_error(404, f'Torrent file not found for: {fname}')
                    return
            elif magnets:
                raw_magnet = magnets[0]
                magnet_dn = extract_magnet_name(raw_magnet)
                magnet_title = magnet_dn or "Magnet Download"
                if download_only:
                    TORRENT_MANAGER.start_background_download(raw_magnet, title=magnet_title)
                    self.send_response(200)
                    self.send_header('Content-Type', 'application/json')
                    self.end_headers()
                    self.wfile.write(json.dumps({'status': 'background_started', 'filename': magnet_title, 'downloadOnly': True}).encode('utf-8'))
                    return
                TORRENT_MANAGER.enqueue_torrent(raw_magnet, filename=magnet_title, high_priority=True)
                stream_url = TORRENT_MANAGER.start_torrent(raw_magnet, title=magnet_title, file_idx=file_idx)
                self.send_response(200)
                self.send_header('Content-Type', 'application/json')
                self.end_headers()
                self.wfile.write(json.dumps({'status': 'started', 'streamUrl': stream_url, 'filename': magnet_title, 'fileIdx': file_idx}).encode('utf-8'))
                return
            else:
                self.send_error(400, 'Missing file or magnet parameter')
                return

        elif path == '/stop_torrent':
            TORRENT_MANAGER.stop()
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps({'status': 'stopped'}).encode('utf-8'))
            return

        elif path == '/torrent_stats':
            import urllib.parse
            qs = urllib.parse.parse_qs(self.path.split('?')[1] if '?' in self.path else '')
            file_query = qs.get('file', [''])[0]
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps(TORRENT_MANAGER.get_stats(file_query)).encode('utf-8'))
            return

        elif path in ('/torrent_files', '/api/torrent_files'):
            import urllib.parse
            qs = urllib.parse.parse_qs(self.path.split('?')[1] if '?' in self.path else '')
            query = qs.get('file', qs.get('torrent', ['']))[0]
            t_path = find_torrent_file(query)
            if not t_path and query:
                cand = os.path.join(UPLOADS_DIR, query)
                if os.path.exists(cand): t_path = cand
            files = parse_torrent_files(t_path) if t_path else []
            resp = {
                "success": bool(files),
                "torrentFile": os.path.basename(t_path) if t_path else query,
                "totalEpisodes": len(files),
                "episodes": files
            }
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.end_headers()
            self.wfile.write(json.dumps(resp).encode('utf-8'))
            return

        elif path in ('/media_info', '/api/media_info'):
            import urllib.parse
            qs = urllib.parse.parse_qs(self.path.split('?')[1] if '?' in self.path else '')
            query = qs.get('file', [''])[0]
            details = get_media_details(query)
            tracks = details.get("audio_tracks", [])
            resp = {
                "filename": query,
                "hasMultipleAudio": len(tracks) > 1,
                "audioTracks": tracks,
                "duration": details.get("duration", 0),
                "durationFormatted": details.get("duration_formatted", ""),
                "videoCodec": details.get("video_codec", "h264")
            }
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Access-Control-Allow-Origin', '*')
            self.end_headers()
            self.wfile.write(json.dumps(resp).encode('utf-8'))
            return

        elif path == '/delete_file':
            import urllib.parse
            raw_query = self.path.split('?', 1)[1] if '?' in self.path else ''
            qs = urllib.parse.parse_qs(raw_query)
            fnames = qs.get('file', [])
            if fnames:
                raw_target = fnames[0]
                success, deleted = delete_media_and_artifacts(raw_target)
                fname = os.path.basename(urllib.parse.unquote(raw_target)).strip()

                broadcast_message({
                    "type": "file_deleted",
                    "filename": fname
                })

                self.send_response(200)
                self.send_header('Content-Type', 'application/json')
                self.send_header('Cache-Control', 'no-cache, no-store, must-revalidate')
                self.end_headers()
                self.wfile.write(json.dumps({
                    'status': 'deleted',
                    'filename': fname,
                    'deleted_count': len(deleted)
                }).encode('utf-8'))
                return
            else:
                self.send_error(400, 'Missing file parameter')
                return

        # 6. Favicon
        elif path == '/favicon.ico':
            self.send_response(204)
            self.end_headers()
            return

        # 6. Server-Sent Events (SSE) Stream
        elif path == '/events':
            self.send_response(200)
            self.send_header('Content-Type', 'text/event-stream')
            self.send_header('Cache-Control', 'no-cache')
            self.send_header('Connection', 'keep-alive')
            self.end_headers()
            
            queue = []
            SSE_SUBSCRIBERS.append(queue)
            try:
                self.wfile.write(b"data: {\"type\": \"connected\"}\n\n")
                self.wfile.flush()
                while True:
                    if queue:
                        msg = queue.pop(0)
                        payload = f"data: {json.dumps(msg)}\n\n".encode('utf-8')
                        self.wfile.write(payload)
                        self.wfile.flush()
                    else:
                        time.sleep(0.5)
            except Exception:
                pass
            finally:
                if queue in SSE_SUBSCRIBERS:
                    SSE_SUBSCRIBERS.remove(queue)
            return

        self.send_error(404, 'Not Found')

    def handle_websocket(self):
        """RFC 6455 WebSocket Handshake and Connection Loop."""
        key = self.headers.get('Sec-WebSocket-Key', '').strip()
        if not key:
            self.send_error(400, 'Missing Sec-WebSocket-Key')
            return

        accept_val = base64.b64encode(hashlib.sha1((key + WS_GUID).encode('utf-8')).digest()).decode('utf-8')
        
        # Handshake response
        self.send_response(101, 'Switching Protocols')
        self.send_header('Upgrade', 'websocket')
        self.send_header('Connection', 'Upgrade')
        self.send_header('Sec-WebSocket-Accept', accept_val)
        self.end_headers()

        sock = self.request
        with WS_CLIENTS_LOCK:
            WS_CLIENTS.append(sock)
        
        client_ip = self.client_address[0]
        print(f"[WebSocket] Samsung TV connected from {client_ip}")

        # Send welcome message
        send_ws_frame(sock, json.dumps({'type': 'connected', 'message': 'Samsung TV File Hub Bridge Online'}))

        # If a live BitTorrent stream is currently running, notify the TV of stats (do not trigger auto-play on connect)
        if TORRENT_MANAGER.current_stream_url:
            send_ws_frame(sock, json.dumps({
                'type': 'torrent_stats_update',
                'streamUrl': TORRENT_MANAGER.current_stream_url,
                'title': TORRENT_MANAGER.current_title,
                'stats': TORRENT_MANAGER.stats
            }))

        # Read frames until disconnect
        try:
            while True:
                header = sock.recv(2)
                if not header or len(header) < 2:
                    break
                b1, b2 = header[0], header[1]
                opcode = b1 & 0x0F
                masked = (b2 & 0x80) != 0
                payload_len = b2 & 0x7F

                if opcode == 0x8: # Close frame
                    break
                elif opcode == 0x9: # Ping
                    # Send Pong (0x8A)
                    sock.sendall(bytes([0x8A, 0x00]))
                    continue

                if payload_len == 126:
                    ext = sock.recv(2)
                    payload_len = struct.unpack('!H', ext)[0]
                elif payload_len == 127:
                    ext = sock.recv(8)
                    payload_len = struct.unpack('!Q', ext)[0]

                mask_key = b''
                if masked:
                    mask_key = sock.recv(4)

                payload_data = b''
                while len(payload_data) < payload_len:
                    chunk = sock.recv(min(payload_len - len(payload_data), 4096))
                    if not chunk:
                        break
                    payload_data += chunk

                # Print incoming messages from TV
                if opcode == 0x1: # Text
                    if masked and mask_key:
                        unmasked = bytes(b ^ mask_key[i % 4] for i, b in enumerate(payload_data))
                    else:
                        unmasked = payload_data
                    try:
                        tv_text = unmasked.decode('utf-8', errors='ignore')
                        print(f"  [TV LOG] {tv_text}")
                        sys.stdout.flush()
                        # Parse JSON commands from TV
                        try:
                            cmd_data = json.loads(tv_text)
                            if isinstance(cmd_data, dict):
                                ctype = cmd_data.get('type')
                                if ctype == 'start_torrent':
                                    fname = cmd_data.get('filename')
                                    magnet = cmd_data.get('magnet')
                                    if fname:
                                        t_path = find_torrent_file(fname)
                                        if t_path and os.path.exists(t_path):
                                            TORRENT_MANAGER.start_torrent(t_path, title=os.path.basename(t_path))
                                    elif magnet:
                                        TORRENT_MANAGER.start_torrent(magnet, title="Magnet Stream")
                                elif ctype == 'stop_torrent':
                                    TORRENT_MANAGER.stop()
                                elif ctype == 'storage_mode_changed':
                                    mode = cmd_data.get('mode', 'usb')
                                    global CURRENT_STORAGE_TARGET
                                    if mode == 'server':
                                        CURRENT_STORAGE_TARGET = 'Server Storage'
                                    elif mode in ('local', 'internal'):
                                        CURRENT_STORAGE_TARGET = 'Samsung TV (Internal Flash)'
                                    else:
                                        CURRENT_STORAGE_TARGET = 'Samsung TV (USB Drive)'
                                    print(f"  [STORAGE TARGET] Updated to: {CURRENT_STORAGE_TARGET}")
                                    broadcast_ws_message({
                                        'type': 'storage_target_update',
                                        'target': CURRENT_STORAGE_TARGET
                                    })
                        except Exception:
                            pass
                    except Exception as e:
                        pass

        except Exception as e:
            pass
        finally:
            with WS_CLIENTS_LOCK:
                if sock in WS_CLIENTS:
                    WS_CLIENTS.remove(sock)
            print(f"[WebSocket] Samsung TV disconnected from {client_ip}")

    def do_DELETE(self):
        self.do_GET()

    def do_POST(self):
        if self.path.startswith('/delete_file') or self.path.startswith('/api/torrent/cancel'):
            self.do_GET()
            return
        if self.path in ('/api/torrent/download', '/api/magnet/download'):
            try:
                content_len = int(self.headers.get('Content-Length', 0))
                body = self.rfile.read(content_len).decode('utf-8')
                data = json.loads(body) if body else {}
                mag = data.get('magnet', '').strip()
                if mag and mag.startswith('magnet:'):
                    dn = extract_magnet_name(mag) or "Magnet Download"
                    TORRENT_MANAGER.start_background_download(mag, title=dn)
                    self.send_response(200)
                    self.send_header('Content-Type', 'application/json')
                    self.end_headers()
                    self.wfile.write(json.dumps({'status': 'background_started', 'filename': dn, 'downloadOnly': True, 'success': True}).encode('utf-8'))
                    return
                else:
                    self.send_response(400)
                    self.send_header('Content-Type', 'application/json')
                    self.end_headers()
                    self.wfile.write(json.dumps({'error': 'Invalid magnet link'}).encode('utf-8'))
                    return
            except Exception as e:
                self.send_response(500)
                self.send_header('Content-Type', 'application/json')
                self.end_headers()
                self.wfile.write(json.dumps({'error': str(e)}).encode('utf-8'))
                return
        if self.path == '/upload':
            try:
                content_type = self.headers.get('Content-Type')
                if not content_type or 'multipart/form-data' not in content_type:
                    self.send_error(400, 'Content-Type must be multipart/form-data')
                    return

                # Parse multipart upload
                form = cgi.FieldStorage(
                    fp=self.rfile,
                    headers=self.headers,
                    environ={'REQUEST_METHOD': 'POST', 'CONTENT_TYPE': content_type}
                )

                if 'file' not in form:
                    self.send_error(400, 'Missing "file" field')
                    return

                file_item = form['file']
                filename = os.path.basename(file_item.filename or f'upload_{uuid.uuid4().hex[:8]}')
                filepath = os.path.join(UPLOADS_DIR, filename)

                file_id = uuid.uuid4().hex[:12]
                print(f"[Upload] Receiving '{filename}'...")

                # Notify TV immediately that an upload has begun
                broadcast_message({
                    'type': 'file_upload_start',
                    'fileId': file_id,
                    'filename': filename,
                    'totalBytes': 0
                })

                # Save file to disk
                file_size = 0
                with open(filepath, 'wb') as f:
                    while chunk := file_item.file.read(64 * 1024):
                        f.write(chunk)
                        file_size += len(chunk)

                print(f"[Upload] Finished '{filename}' ({file_size} bytes)")

                # Background Torrent Download Management:
                # When a torrent file is received, start downloading it in the background on the Server,
                # even if the TV is offline or disconnected.
                if filename.lower().endswith('.torrent'):
                    print(f"[Queue] Received torrent file '{filename}'. Enqueuing autonomous background download on Server.")
                    TORRENT_MANAGER.enqueue_torrent(filepath, filename=filename, high_priority=False)

                # Broadcast notification to connected TV apps
                import urllib.parse
                event_msg = {
                    'type': 'file_upload_complete',
                    'fileId': file_id,
                    'filename': filename,
                    'totalBytes': file_size,
                    'downloadUrl': f'/files/{urllib.parse.quote(filename)}'
                }
                broadcast_message(event_msg)

                self.send_response(200)
                self.send_header('Content-Type', 'application/json')
                self.end_headers()
                res = json.dumps({'ok': True, 'filename': filename, 'size': file_size}).encode('utf-8')
                self.wfile.write(res)
            except Exception as e:
                print(f"[Upload Error] {e}", file=sys.stderr)
                self.send_error(500, f'Upload failed: {str(e)}')
            return

        self.send_error(404, 'Not Found')

def run_server(port=PORT):
    bind_target = BIND_IP if BIND_IP else '0.0.0.0'
    try:
        server = ThreadedHTTPServer((bind_target, port), FileHubRequestHandler)
    except OSError as e:
        if bind_target == '0.0.0.0':
            print(f"[Server] 0.0.0.0:{port} busy/unavailable ({e}), binding to {HOST_IP}:{port} instead...")
            server = ThreadedHTTPServer((HOST_IP, port), FileHubRequestHandler)
            bind_target = HOST_IP
        else:
            raise
    print(f"================================================================")
    print(f" Samsung TV File Hub - Companion Transfer Bridge")
    print(f" Bound Interface:       {bind_target}:{port}")
    print(f" Web Sender running at: http://localhost:{port}/")
    print(f" Network Sender URL:    http://{HOST_IP}:{port}/")
    print(f" Torrent Stream Port:   {TORRENT_STREAM_PORT}")
    print(f" Storage Directory:     {UPLOADS_DIR}")
    print(f"================================================================")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nShutting down server...")
        server.server_close()

if __name__ == '__main__':
    run_server()
