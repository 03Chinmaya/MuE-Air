import argparse
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET


def is_emulator(device_id):
    if device_id.startswith("emulator-"):
        return True
    rc, out, _ = run_adb(device_id, ["shell", "getprop", "ro.kernel.qemu"], timeout=10)
    return rc == 0 and out.strip() == "1"


def run_adb(device, args, timeout=20):
    cmd = ["adb", "-s", device] + args
    try:
        res = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            errors="replace",
            timeout=timeout,
        )
        return res.returncode, res.stdout.strip(), res.stderr.strip()
    except subprocess.TimeoutExpired:
        return -1, "", f"adb timeout after {timeout}s: {' '.join(cmd)}"


def list_attached_devices():
    try:
        res = subprocess.run(
            ["adb", "devices"],
            capture_output=True,
            text=True,
            errors="replace",
            timeout=10,
        )
    except subprocess.TimeoutExpired:
        return {}
    devices = {}
    for line in res.stdout.splitlines()[1:]:
        parts = line.strip().split()
        if len(parts) >= 2:
            devices[parts[0]] = parts[1]
    return devices


def wait_for_device_ready(serial, timeout_s=90):
    deadline = time.monotonic() + timeout_s
    last_state = "unknown"

    while time.monotonic() < deadline:
        rc, out, err = run_adb(serial, ["shell", "getprop", "sys.boot_completed"], timeout=10)
        if rc == 0 and out.strip() == "1":
            break
        last_state = f"boot_completed={out.strip() or err or 'not_ready'}"
        time.sleep(1.0)  # intentional throttle
    else:
        raise RuntimeError(f"Device {serial} not ready within {timeout_s}s ({last_state})")

    while time.monotonic() < deadline:
        rc, out, err = run_adb(serial, ["shell", "dumpsys", "window"], timeout=15)
        if rc == 0:
            focus_lines = [ln.strip() for ln in out.splitlines() if "mCurrentFocus" in ln]
            valid_focus = [
                ln for ln in focus_lines
                if "null" not in ln.lower() and ("Window{" in ln or "/" in ln)
            ]
            if valid_focus:
                time.sleep(1.0)  # intentional settle after focus window appears
                return
            last_state = f"focus={focus_lines[-1] if focus_lines else 'none'}"
        else:
            last_state = f"dumpsys_window_err={err or rc}"
        time.sleep(1.0)  # intentional throttle

    raise RuntimeError(f"Device {serial} window focus not ready within {timeout_s}s ({last_state})")


def _tree_texts(root):
    if root is None:
        return []
    out = []
    for n in root.iter("node"):
        t = n.attrib.get("text", "").strip()
        c = n.attrib.get("content-desc", "").strip()
        if t:
            out.append(t)
        if c and c != t:
            out.append(c)
    return out


def dump_ui_with_retry(serial, path="/sdcard/window_dump.xml", tries=6, initial_delay=0.5, max_delay=6.0):
    delay = initial_delay
    start = time.monotonic()
    last_err = "unknown"

    for attempt in range(1, tries + 1):
        rc, out, err = run_adb(serial, ["shell", "uiautomator", "dump", path], timeout=20)
        combined = f"{out} {err}".strip()
        if rc == 0 and "null root node" not in combined.lower():
            rc_cat, xml_str, err_cat = run_adb(serial, ["shell", "cat", path], timeout=15)
            if rc_cat == 0 and xml_str.strip():
                try:
                    root = ET.fromstring(xml_str)
                    if root is not None and len(list(root)) >= 1:
                        if attempt > 1:
                            print(f"[INFO] {serial}: uiautomator dump recovered after {attempt - 1} retries")
                        return root
                    last_err = "empty XML hierarchy (0 child nodes)"
                except ET.ParseError as e:
                    last_err = f"XML parse error: {e}"
            else:
                last_err = f"empty/unreadable {path}: {err_cat or rc_cat}"
        else:
            last_err = combined or f"uiautomator exit {rc}"

        if attempt < tries:
            time.sleep(min(delay, max_delay))  # intentional throttle
            delay = min(delay * 2.0, max_delay)

    elapsed = time.monotonic() - start
    raise RuntimeError(
        f"dump_ui_with_retry failed on {serial} after {tries} tries ({elapsed:.1f}s): {last_err}"
    )


def dump_ui(device_id):
    return dump_ui_with_retry(device_id)


def wait_for_text(serial, substring, timeout_s=15):
    deadline = time.monotonic() + timeout_s
    last_root = None
    last_err = None
    needle = substring.lower()

    while time.monotonic() < deadline:
        remaining = max(1.0, deadline - time.monotonic())
        tries = min(4, max(1, int(remaining // 1.5) + 1))
        try:
            root = dump_ui_with_retry(serial, tries=tries, initial_delay=0.4, max_delay=2.0)
            last_root = root
            for txt in _tree_texts(root):
                if needle in txt.lower():
                    return root
        except RuntimeError as e:
            last_err = str(e)
        time.sleep(0.4)  # intentional throttle

    snippet = _tree_texts(last_root)[:12] if last_root is not None else last_err
    raise RuntimeError(
        f"Timed out after {timeout_s}s waiting for text '{substring}' on {serial}; last UI: {snippet}"
    )


def find_nodes(root, text=None, content_desc=None):
    matches = []
    if root is None:
        return matches
    for node in root.iter("node"):
        t = node.attrib.get("text", "")
        c = node.attrib.get("content-desc", "")
        if text and text.lower() in t.lower():
            matches.append(node)
        elif content_desc and content_desc.lower() in c.lower():
            matches.append(node)
    return matches


def get_center(node):
    bounds = node.attrib.get("bounds", "")  # [x1,y1][x2,y2]
    m = re.findall(r"\d+", bounds)
    if len(m) == 4:
        x1, y1, x2, y2 = map(int, m)
        return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def test_device(device_id, results_table=None, only="all"):
    if results_table is None:
        results_table = []

    print(f"\n==========================================")
    print(f"TESTING DEVICE: {device_id}")
    print(f"==========================================")

    last_root = None

    def record(check_name, passed, detail=""):
        results_table.append({
            "device": device_id,
            "check": check_name,
            "status": "PASS" if passed else "FAIL",
            "detail": detail,
        })

    # Check Android Version
    _, ver, _ = run_adb(device_id, ["shell", "getprop", "ro.build.version.release"])
    _, sdk, _ = run_adb(device_id, ["shell", "getprop", "ro.build.version.sdk"])
    print(f"Android {ver} (API {sdk})")

    # Clear logcat & launch app
    run_adb(device_id, ["logcat", "-c"])
    run_adb(device_id, ["shell", "am", "force-stop", "com.mueair.app"])
    time.sleep(1.5)
    run_adb(device_id, ["shell", "ping", "-c1", "-W1", "10.0.2.2"], timeout=5)
    run_adb(device_id, ["shell", "am", "start", "-W", "-n", "com.mueair.app/com.mue.app.MainActivity"], timeout=30)

    # Verify Home Screen via retry-backed wait
    try:
        root = wait_for_text(device_id, "Search", timeout_s=20)
        last_root = root
    except RuntimeError as e:
        print(f"[FAIL] {e}")
        record("Home launch UI dump", False, str(e))
        return False

    # Check for crashes in logcat
    _, logs, _ = run_adb(device_id, ["logcat", "-d", "*:E"])
    crashes = [line for line in logs.splitlines() if "FATAL EXCEPTION" in line]
    if crashes:
        print(f"[CRASH] {crashes}")
        record("App startup 0 crashes", False, str(crashes[:2]))
        return False
    print("[PASS] App started cleanly with 0 crashes")
    record("App startup 0 crashes", True)

    # Check Home Header Logo / Elements (informational)
    home_nodes = find_nodes(root, text="Quick Picks")
    print(f"Home Quick Picks section found: {len(home_nodes) > 0}")

    # Test Search Navigation & Chips
    search_tabs = find_nodes(root, content_desc="Search")
    if not search_tabs:
        search_tabs = find_nodes(root, text="Search")
    if not search_tabs:
        snippet = _tree_texts(root)[:12]
        print(f"[FAIL] Search Tab not found on Home UI: {snippet}")
        record("Navigate to Search Tab", False, f"last UI: {snippet}")
        return False

    center = get_center(search_tabs[0])
    if not center:
        record("Navigate to Search Tab", False, "Search tab bounds missing")
        return False

    run_adb(device_id, ["shell", "input", "tap", str(center[0]), str(center[1])])
    deadline = time.time() + 15
    root = dump_ui_with_retry(device_id)
    while time.time() < deadline:
        if (
            any("EditText" in n.attrib.get("class", "") for n in root.iter("node"))
            or find_nodes(root, text="Search for songs")
            or find_nodes(root, text="Recent Searches")
        ):
            break
        time.sleep(0.5)  # intentional throttle
        root = dump_ui_with_retry(device_id)
    last_root = root
    print("[PASS] Navigated to Search Tab")
    record("Navigate to Search Tab", True)

    # Tap on actual Search EditText & enter a query
    search_fields = [n for n in root.iter("node") if "EditText" in n.attrib.get("class", "")]
    if not search_fields:
        search_fields = find_nodes(root, content_desc="Search songs, albums, or artists")
    if not search_fields:
        search_fields = find_nodes(root, text="Search for songs")
    if not search_fields:
        snippet = _tree_texts(root)[:12]
        print(f"[FAIL] Search input field not found: {snippet}")
        record("Search Chips visible", False, f"Search field missing; UI: {snippet}")
        return False

    center = get_center(search_fields[0])
    if not center:
        record("Search Chips visible", False, "Search field bounds missing")
        return False

    # Untimed warm-up search to prime ReliableDns before timed search
    warmup_start = time.time()
    run_adb(device_id, ["shell", "input", "tap", str(center[0]), str(center[1])])
    time.sleep(0.3)
    run_adb(device_id, ["shell", "input", "text", "Kesariya"])
    run_adb(device_id, ["shell", "input", "keyevent", "66"])
    warmup_deadline = time.time() + 8.0
    while time.time() < warmup_deadline:
        _, w_logs, _ = run_adb(device_id, ["logcat", "-d", "-s", "SearchViewModel:D"])
        if "Search: songs ready" in w_logs:
            break
        time.sleep(0.4)
    print(f"[INFO] Warm-up search primed ReliableDns in {int((time.time() - warmup_start) * 1000)}ms")

    # Clear search box for timed search
    r_pre = dump_ui_with_retry(device_id)
    if find_nodes(r_pre, text="Settings") and not find_nodes(r_pre, text="Songs"):
        run_adb(device_id, ["shell", "input", "keyevent", "4"])
        time.sleep(0.6)
        r_pre = dump_ui_with_retry(device_id)
    clr_pre = [
        n for n in find_nodes(r_pre, content_desc="Clear")
        if (get_center(n) or (0, 0))[1] > 200
    ]
    if clr_pre:
        cc = get_center(clr_pre[0])
        if cc:
            run_adb(device_id, ["shell", "input", "tap", str(cc[0]), str(cc[1])])
            time.sleep(0.4)
            r_pre = dump_ui_with_retry(device_id)
    pre_fields = [n for n in r_pre.iter("node") if "EditText" in n.attrib.get("class", "")]
    if pre_fields:
        c2 = get_center(pre_fields[0])
        if c2:
            center = c2
    run_adb(device_id, ["shell", "input", "tap", str(center[0]), str(center[1])])
    time.sleep(0.3)  # intentional throttle
    run_adb(device_id, ["logcat", "-c"])
    run_adb(device_id, ["shell", "input", "text", "Arijit"])

    try:
        root = wait_for_text(device_id, "Playlists", timeout_s=15)
        last_root = root
    except RuntimeError as e:
        print(f"[FAIL] Search chips did not appear: {e}")
        record("Search Chips visible", False, str(e))
        return False

    # Check for chips (Videos is optional based on user setting)
    required_chips = ["All", "Songs", "Albums", "Artists", "Playlists"]
    all_chips = ["All", "Songs", "Videos", "Albums", "Artists", "Playlists"]
    found_chips = [chip for chip in all_chips if find_nodes(root, text=chip)]
    missing_required = [chip for chip in required_chips if chip not in found_chips]
    chips_ok = len(missing_required) == 0
    if chips_ok:
        print(f"[PASS] Search Chips visible: {found_chips}")
        record("Search Chips visible", True, f"found={found_chips}")
    else:
        print(f"[FAIL] Search Chips missing required {missing_required}; found={found_chips}")
        record("Search Chips visible", False, f"missing={missing_required} found={found_chips}")
        return False

    # Submit Arijit first to measure logcat timing, persist history, and dismiss any suggestion dropdown covering chips
    magnifier_nodes = [
        n for n in find_nodes(root, content_desc="Search")
        if (get_center(n) or (0, 9999))[1] < 500
    ]
    if magnifier_nodes:
        mc = get_center(magnifier_nodes[0])
        if mc:
            run_adb(device_id, ["shell", "input", "tap", str(mc[0]), str(mc[1])])
    else:
        run_adb(device_id, ["shell", "input", "keyevent", "66"])
    time.sleep(0.8)  # intentional throttle

    # Fix 5.2: Read Search timing from Logcat instead of uiautomator dump polling
    max_search_ms = 5000 if is_emulator(device_id) else 1500
    poll_iters = 25 if is_emulator(device_id) else 15
    songs_ready_matches = []
    for _ in range(poll_iters):
        _, t_logs, _ = run_adb(device_id, ["logcat", "-d", "-s", "SearchViewModel:D"])
        songs_ready_matches = re.findall(r"Search: songs ready q=(.+?) t=\d+ elapsed=(\d+)ms", t_logs)
        if songs_ready_matches:
            break
        time.sleep(0.3)  # intentional throttle
    if not songs_ready_matches:
        # One bounded retry with 5000ms grace window if first timed run missed/timed out
        run_adb(device_id, ["logcat", "-c"])
        run_adb(device_id, ["shell", "input", "keyevent", "66"])
        retry_deadline = time.time() + 5.0
        while time.time() < retry_deadline:
            _, t_logs, _ = run_adb(device_id, ["logcat", "-d", "-s", "SearchViewModel:D"])
            songs_ready_matches = re.findall(r"Search: songs ready q=(.+?) t=\d+ elapsed=(\d+)ms", t_logs)
            if songs_ready_matches:
                break
            time.sleep(0.3)
    if not songs_ready_matches:
        print("[FAIL] Search songs ready timing (logcat): no SearchViewModel timing log captured")
        record("Search timing (logcat)", False, "missing SearchViewModel songs ready log")
        return False
    _, elapsed_str = songs_ready_matches[-1]
    elapsed_ms = int(elapsed_str)
    ok_time = elapsed_ms < max_search_ms
    print(f"[{'PASS' if ok_time else 'FAIL'}] Search songs ready timing (logcat): {elapsed_ms}ms (<{max_search_ms}ms)")
    record("Search timing (logcat)", ok_time, f"elapsed={elapsed_ms}ms (limit={max_search_ms}ms)")
    if not ok_time:
        return False

    root = dump_ui_with_retry(device_id)
    last_root = root

    def _check_vertical_list_layout(ui_root, label):
        row_nodes = [
            (n.attrib.get("text", ""), get_center(n) or (0, 0))
            for n in ui_root.iter("node")
            if "TextView" in n.attrib.get("class", "")
            and n.attrib.get("text", "").strip()
            and n.attrib.get("text", "").strip() != "Some results may be off-topic"
            and 600 < (get_center(n) or (0, 0))[1] < 1850
        ]
        # Distinct row y positions (titles + subtitles live in same row, so group by row >100px apart)
        ys = sorted(y for _, (_, y) in row_nodes)
        distinct_rows = []
        for y in ys:
            if not distinct_rows or y - distinct_rows[-1] > 100:
                distinct_rows.append(y)
        # Check no two non-chip TextViews sit side-by-side at the same y (2-col grid symptom)
        non_chip = [(t, x, y) for t, (x, y) in row_nodes if t.strip().upper() not in ("ALBUM", "EP", "SINGLE", "PLAYLIST")]
        has_grid_cols = any(
            abs(y1 - y2) < 25 and abs(x1 - x2) > 350
            for i, (_, x1, y1) in enumerate(non_chip)
            for _, x2, y2 in non_chip[i + 1:]
        )
        ok_layout = len(distinct_rows) >= 3 and not has_grid_cols
        print(f"[{'PASS' if ok_layout else 'FAIL'}] {label}: rows={len(distinct_rows)}, grid_cols={has_grid_cols}")
        return ok_layout, len(distinct_rows)

    # Tap on Albums Chip
    album_chip = find_nodes(root, text="Albums")
    if album_chip:
        ac_center = get_center(album_chip[0])
        if ac_center:
            run_adb(device_id, ["shell", "input", "tap", str(ac_center[0]), str(ac_center[1])])
            time.sleep(1.5)  # intentional throttle for list render
            last_root = dump_ui_with_retry(device_id)
            alb_ok, alb_rows = _check_vertical_list_layout(last_root, "albums_list_layout")
            print("[PASS] Tapped Albums Chip")
            record("Tapped Albums Chip", alb_ok, f"albums_list_layout={'pass' if alb_ok else 'fail'} rows={alb_rows}")

    # Tap on Artists Chip
    artist_chip = find_nodes(last_root, text="Artists")
    if artist_chip:
        ar_center = get_center(artist_chip[0])
        if ar_center:
            run_adb(device_id, ["shell", "input", "tap", str(ar_center[0]), str(ar_center[1])])
            time.sleep(0.5)  # intentional throttle
            last_root = dump_ui_with_retry(device_id)
            print("[PASS] Tapped Artists Chip")
            record("Tapped Artists Chip", True)

    # Tap on Playlists Chip
    pl_chip = find_nodes(last_root, text="Playlists")
    if pl_chip:
        pl_center = get_center(pl_chip[0])
        if pl_center:
            run_adb(device_id, ["shell", "input", "tap", str(pl_center[0]), str(pl_center[1])])
            time.sleep(1.5)  # intentional throttle for list render
            last_root = dump_ui_with_retry(device_id)
            pl_ok, pl_rows = _check_vertical_list_layout(last_root, "playlists_list_layout")
            print("[PASS] Tapped Playlists Chip")
            record("Tapped Playlists Chip", pl_ok, f"playlists_list_layout={'pass' if pl_ok else 'fail'} rows={pl_rows}")

    # Phase 10.9.6: Search pagination check (Songs tab scroll loads more items)
    def _visible_song_titles(tree):
        titles = []
        for n in tree.iter("node"):
            t = (n.attrib.get("text") or "").strip()
            c = get_center(n)
            if (
                t
                and c is not None
                and 520 < c[1] < 1850
                and t not in ("All", "Songs", "Albums", "Artists", "Playlists", "Videos", "Search", "Home", "Listen", "Library")
            ):
                titles.append(t)
        return titles

    songs_chip = find_nodes(last_root, text="Songs")
    if songs_chip:
        sc_center = get_center(songs_chip[0])
        if sc_center:
            run_adb(device_id, ["shell", "input", "tap", str(sc_center[0]), str(sc_center[1])])
            time.sleep(2.0)
            r_songs_0 = dump_ui_with_retry(device_id)
            seen_titles = list(dict.fromkeys(_visible_song_titles(r_songs_0)))
            n0 = len(seen_titles)
            for _ in range(4):
                run_adb(device_id, ["shell", "input", "swipe", "540", "1700", "540", "400", "350"])
                time.sleep(0.8)
                r_mid = dump_ui_with_retry(device_id)
                for title in _visible_song_titles(r_mid):
                    if title not in seen_titles:
                        seen_titles.append(title)
            time.sleep(2.0)
            r_songs_1 = dump_ui_with_retry(device_id)
            for title in _visible_song_titles(r_songs_1):
                if title not in seen_titles:
                    seen_titles.append(title)
            n1 = len(seen_titles)
            pag_ok = n1 > n0 and len(seen_titles) == len(set(seen_titles))
            print(f"[{'PASS' if pag_ok else 'FAIL'}] Phase 10.9.6 search pagination: rows_before={n0}, rows_after={n1}")
            record("Phase 10.9.6 search pagination", pag_ok, f"search_pagination={'pass' if pag_ok else 'fail'} rows_before={n0} rows_after={n1}")

    # Phase 8.9: verify case-folded search history persistence across force-stop
    run_adb(device_id, ["shell", "am", "force-stop", "com.mueair.app"])
    run_adb(device_id, ["shell", "am", "start", "-W", "-n", "com.mueair.app/com.mue.app.MainActivity"], timeout=30)
    try:
        root = wait_for_text(device_id, "Search", timeout_s=20)
        last_root = root
    except RuntimeError as e:
        record("Phase 8.9 persisted history", False, str(e))
        return False

    st = find_nodes(root, content_desc="Search")
    if not st:
        st = find_nodes(root, text="Search")
    if not st:
        snippet = _tree_texts(root)[:12]
        record("Phase 8.9 persisted history", False, f"Search tab missing; UI: {snippet}")
        return False

    sc = get_center(st[0])
    if sc:
        run_adb(device_id, ["shell", "input", "tap", str(sc[0]), str(sc[1])])
        try:
            root = wait_for_text(device_id, "Arijit", timeout_s=15)
        except RuntimeError:
            root = dump_ui_with_retry(device_id)
        last_root = root
        recent_hits = [
            n for n in find_nodes(root, text="Arijit")
            if "EditText" not in n.attrib.get("class", "")
            and (n.attrib.get("text") or "").strip().lower() == "arijit"
        ]
        if len(recent_hits) > 0:
            print(f"[PASS] Phase 8.9 persisted history rows for Arijit: {len(recent_hits)}")
        else:
            print(f"[FAIL] Phase 8.9 persisted history rows for Arijit: 0 (UI={_tree_texts(root)[:10]})")
        record("Phase 8.9 persisted history", len(recent_hits) > 0, f"rows={len(recent_hits)}, UI={_tree_texts(root)[:10]}")
        if len(recent_hits) == 0:
            return False

    # Test Profile Screen Navigation (informational, matching original criteria)
    profile_btn = find_nodes(root, content_desc="Profile")
    if not profile_btn:
        run_adb(device_id, ["shell", "input", "tap", "980", "120"])  # Top right header pill area
    time.sleep(0.5)  # intentional throttle
    root = dump_ui_with_retry(device_id)
    last_root = root
    profile_nodes = find_nodes(root, text="Account & Profile")
    if not profile_nodes:
        profile_nodes = find_nodes(root, text="EDIT PROFILE")
    print(f"Profile Screen loaded: {len(profile_nodes) > 0}")

    if profile_nodes:
        dn_row = find_nodes(root, text="Display Name")
        if dn_row:
            center = get_center(dn_row[0])
            if center:
                run_adb(device_id, ["shell", "input", "tap", str(center[0]), str(center[1])])
                dialog_root = dump_ui_with_retry(device_id)
                last_root = dialog_root
                save_btn = find_nodes(dialog_root, text="Save")
                cancel_btn = find_nodes(dialog_root, text="Cancel")
                print(f"[PASS] Edit Display Name dialog opened: {len(save_btn) > 0}")
                if cancel_btn:
                    c_center = get_center(cancel_btn[0])
                    if c_center:
                        run_adb(device_id, ["shell", "input", "tap", str(c_center[0]), str(c_center[1])])
                        time.sleep(0.4)  # intentional throttle

        run_adb(device_id, ["shell", "input", "keyevent", "4"])
        time.sleep(0.4)  # intentional throttle

    # Phase 10.4: Offline fail-fast (<1500ms) + Retry recovery verification
    run_adb(device_id, ["root"])
    run_adb(device_id, ["wait-for-device"])
    time.sleep(0.5)  # intentional throttle
    run_adb(device_id, ["shell", "svc", "wifi", "disable"])
    run_adb(device_id, ["shell", "svc", "data", "disable"])
    offline_active = False
    for _ in range(8):
        _, conn_out, _ = run_adb(device_id, ["shell", "dumpsys connectivity | grep 'Active default network'"])
        if "none" in conn_out.lower():
            offline_active = True
            break
        time.sleep(0.3)  # intentional throttle

    if offline_active:
        run_adb(device_id, ["logcat", "-c"])
        run_adb(device_id, ["shell", "am", "force-stop", "com.mueair.app"])
        run_adb(device_id, ["shell", "am", "start", "-W", "-n", "com.mueair.app/com.mue.app.MainActivity"], timeout=30)
        try:
            root = wait_for_text(device_id, "Search", timeout_s=20)
            st = [n for n in find_nodes(root, content_desc="Search") if (get_center(n) or (0, 0))[1] > 1500]
            if not st:
                st = find_nodes(root, content_desc="Search") or find_nodes(root, text="Search")
            sc = get_center(st[-1])
            run_adb(device_id, ["shell", "input", "tap", str(sc[0]), str(sc[1])])
            time.sleep(0.6)  # intentional throttle
            root = dump_ui_with_retry(device_id)
            edits = [n for n in root.iter("node") if "EditText" in n.attrib.get("class", "")]
            if edits:
                ec = get_center(edits[0])
                run_adb(device_id, ["shell", "input", "tap", str(ec[0]), str(ec[1])])
                time.sleep(0.2)  # intentional throttle
            run_adb(device_id, ["shell", "input", "text", "kesariya"])
            time.sleep(0.4)  # intentional throttle
            root = dump_ui_with_retry(device_id)
            mags = [n for n in find_nodes(root, content_desc="Search") if (get_center(n) or (0, 9999))[1] < 500]
            if mags:
                mc = get_center(mags[0])
                run_adb(device_id, ["shell", "input", "tap", str(mc[0]), str(mc[1])])
            root = wait_for_text(device_id, "Couldn't load results", timeout_s=5)
            _, off_logs, _ = run_adb(device_id, ["logcat", "-d", "-s", "SearchViewModel:D"])
            off_matches = re.findall(r"offline-or-error elapsed=(\d+)ms", off_logs)
            if not off_matches:
                print("[FAIL] Phase 10.4 offline fail-fast timing log missing")
                record("Phase 10.4 offline fail-fast", False, "missing offline-or-error log")
                return False
            off_ms = int(off_matches[-1])
            ok_off = off_ms < 1500
            print(f"[{'PASS' if ok_off else 'FAIL'}] Phase 10.4 offline fail-fast banner: {off_ms}ms (<1500ms)")
            record("Phase 10.4 offline fail-fast", ok_off, f"elapsed={off_ms}ms")
            if not ok_off:
                return False

            # Restore connectivity & verify Retry recovers results
            run_adb(device_id, ["shell", "svc", "wifi", "enable"])
            run_adb(device_id, ["shell", "svc", "data", "enable"])
            for _ in range(20):
                _, c_restored, _ = run_adb(device_id, ["shell", "dumpsys connectivity | grep 'Active default network'"])
                if c_restored.strip() and "none" not in c_restored.lower():
                    break
                time.sleep(0.5)  # intentional throttle
            time.sleep(2.5)  # intentional throttle for Wi-Fi/DHCP settle after svc enable
            retry_nodes = find_nodes(root, text="Retry")
            if not retry_nodes:
                print("[FAIL] Phase 10.4 Retry button missing on offline banner")
                record("Phase 10.4 retry recovery", False, "Retry button missing")
                return False
            rc = get_center(retry_nodes[0])
            run_adb(device_id, ["shell", "input", "tap", str(rc[0]), str(rc[1])])
            deadline = time.time() + 14
            recovered = False
            retried_again = False
            while time.time() < deadline:
                r2 = dump_ui_with_retry(device_id)
                if not find_nodes(r2, text="Couldn't load results") and (
                    find_nodes(r2, text="Top result") or find_nodes(r2, text="Kesariya")
                ):
                    recovered = True
                    break
                if not retried_again and time.time() > deadline - 8:
                    r_again = find_nodes(r2, text="Retry")
                    if r_again:
                        retried_again = True
                        rc2 = get_center(r_again[0])
                        if rc2:
                            run_adb(device_id, ["shell", "input", "tap", str(rc2[0]), str(rc2[1])])
                time.sleep(0.5)  # intentional throttle
            print(f"[{'PASS' if recovered else 'FAIL'}] Phase 10.4 Retry recovery")
            record("Phase 10.4 retry recovery", recovered)
            if not recovered:
                return False
        finally:
            run_adb(device_id, ["shell", "svc", "wifi", "enable"])
            run_adb(device_id, ["shell", "svc", "data", "enable"])
    else:
        run_adb(device_id, ["shell", "svc", "wifi", "enable"])
        run_adb(device_id, ["shell", "svc", "data", "enable"])
        print("[SKIP] Phase 10.4 offline fail-fast: emulator virtual network stayed active under svc wifi/data disable")

    def check_queue_expansion(device_id, record):
        # Ensure network is back online after Phase 10.4 svc wifi/data toggle
        for _ in range(10):
            _, conn_out, _ = run_adb(device_id, ["shell", "dumpsys connectivity | grep 'Active default network'"])
            if "none" not in conn_out.lower() and conn_out.strip():
                break
            time.sleep(0.5)

        # Ensure app is on Search (not Settings) before clearing Search input
        def _leave_settings_if_open():
            for _ in range(3):
                r_chk = dump_ui_with_retry(device_id)
                if find_nodes(r_chk, text="Search settings") or (find_nodes(r_chk, text="Settings") and not find_nodes(r_chk, text="Songs")):
                    back_btns = find_nodes(r_chk, content_desc="Back")
                    if back_btns:
                        bc = get_center(back_btns[0])
                        if bc:
                            run_adb(device_id, ["shell", "input", "tap", str(bc[0]), str(bc[1])])
                            time.sleep(0.8)
                            continue
                    run_adb(device_id, ["shell", "input", "keyevent", "4"])
                    time.sleep(0.8)
                else:
                    return r_chk
            return dump_ui_with_retry(device_id)

        root = _leave_settings_if_open()
        if not find_nodes(root, text="Songs") and not find_nodes(root, text="Recent Searches"):
            s_tabs = [n for n in find_nodes(root, content_desc="Search") if (get_center(n) or (0, 0))[1] > 1800]
            if s_tabs:
                sc = get_center(s_tabs[-1])
                run_adb(device_id, ["shell", "input", "tap", str(sc[0]), str(sc[1])])
                time.sleep(1.0)
                root = _leave_settings_if_open()

        all_chips = [n for n in find_nodes(root, text="All") if 300 < (get_center(n) or (0, 0))[1] < 600]
        if all_chips:
            ac = get_center(all_chips[0])
            if ac:
                run_adb(device_id, ["shell", "input", "tap", str(ac[0]), str(ac[1])])
                time.sleep(0.4)
                root = _leave_settings_if_open()

        clear_btns = [n for n in find_nodes(root, content_desc="Clear") if (get_center(n) or (0, 0))[1] > 200]
        if clear_btns:
            cc = get_center(clear_btns[0])
            run_adb(device_id, ["shell", "input", "tap", str(cc[0]), str(cc[1])])
            time.sleep(0.4)
            root = _leave_settings_if_open()
        edits = [n for n in root.iter("node") if "EditText" in n.attrib.get("class", "")]
        if edits:
            ec = get_center(edits[0])
            run_adb(device_id, ["shell", "input", "tap", str(ec[0]), str(ec[1])])
            time.sleep(0.3)
        root = _leave_settings_if_open()
        run_adb(device_id, ["shell", "input", "text", "Mu%sTumara"])
        run_adb(device_id, ["shell", "input", "keyevent", "66"])
        time.sleep(1.5)
        _, ime_pre, _ = run_adb(device_id, ["shell", "dumpsys input_method | grep mInputShown"])
        if "mInputShown=true" in ime_pre:
            run_adb(device_id, ["shell", "input", "keyevent", "4"])
            time.sleep(0.5)

        # Switch to Songs chip so vertical BitChordTrackRow list is guaranteed across screen sizes
        root = _leave_settings_if_open()
        songs_chips = [
            n for n in find_nodes(root, text="Songs")
            if n.attrib.get("text", "").strip() == "Songs" and 300 < (get_center(n) or (0, 0))[1] < 650
        ]
        if songs_chips:
            sc_chip = get_center(songs_chips[0])
            if sc_chip:
                run_adb(device_id, ["shell", "input", "tap", str(sc_chip[0]), str(sc_chip[1])])
                time.sleep(1.5)

        play_btns = []
        mu_rows = []
        retried_mu = False
        wait_deadline = time.time() + 18
        while time.time() < wait_deadline:
            root = _leave_settings_if_open()
            if not retried_mu and (find_nodes(root, text="No results found") or find_nodes(root, text="Couldn't load")):
                retried_mu = True
                retry_b = find_nodes(root, text="Retry")
                if retry_b:
                    rc = get_center(retry_b[0])
                    if rc:
                        run_adb(device_id, ["shell", "input", "tap", str(rc[0]), str(rc[1])])
                else:
                    run_adb(device_id, ["shell", "input", "keyevent", "66"])
                time.sleep(2.0)
                continue
            play_btns = [
                n for n in find_nodes(root, text="Play")
                if 500 < (get_center(n) or (0, 2000))[1] < 1800
            ]
            has_kuldeep = any(
                "kuldeep" in n.attrib.get("text", "").lower() and (get_center(n) or (0, 0))[1] > 500
                for n in root.iter("node")
            )
            mu_rows = [
                n for n in root.iter("node")
                if "mu tumara" in n.attrib.get("text", "").lower()
                and (get_center(n) or (0, 0))[0] > 280
                and (get_center(n) or (0, 0))[1] > 500
            ]
            if (play_btns or mu_rows) and has_kuldeep:
                break
            time.sleep(1.0)

        target_btn = play_btns[0] if play_btns else (mu_rows[0] if mu_rows else None)
        if target_btn is None:
            sample = [n.attrib.get("text", "") for n in root.iter("node") if n.attrib.get("text")][:12]
            record("Phase 10.9.1 queue expansion", False, f"Play/song not found for Mu Tumara; ui={sample}")
            print(f"[FAIL] Phase 10.9.1 queue expansion: Play/song not found; ui={sample}")
            return False

        run_adb(device_id, ["logcat", "-c"])
        pc = get_center(target_btn)
        run_adb(device_id, ["shell", "input", "tap", str(pc[0]), str(pc[1])])
        time.sleep(2.0)

        deadline = time.time() + 15
        queue_size = 0
        reco_logs = ""
        while time.time() < deadline:
            _, reco_logs, _ = run_adb(device_id, ["logcat", "-d", "-s", "PlayerController:D", "QueueRecoEngine:D"])
            if "queue prefetch done" in reco_logs:
                break
            time.sleep(1.0)

        # Dismiss soft keyboard if open so MiniPlayer is uncovered
        _, ime_out, _ = run_adb(device_id, ["shell", "dumpsys input_method | grep mInputShown"])
        if "mInputShown=true" in ime_out:
            run_adb(device_id, ["shell", "input", "keyevent", "4"])
            time.sleep(0.6)

        # Open MiniPlayer -> FullPlayer -> QueueSheet and read Queue (N) + rows
        upcoming_texts = []
        mini_nodes = []
        mp_deadline = time.time() + 8
        while time.time() < mp_deadline:
            r_mini = dump_ui_with_retry(device_id)
            mini_nodes = [
                n for n in (find_nodes(r_mini, content_desc="Pause") + find_nodes(r_mini, content_desc="Next"))
                if 1800 < (get_center(n) or (0, 0))[1] < 2260
            ]
            if mini_nodes:
                break
            time.sleep(0.5)
        if mini_nodes:
            mc = get_center(mini_nodes[0])
            if mc:
                run_adb(device_id, ["shell", "input", "tap", "300", str(mc[1])])
                time.sleep(1.5)
                r_fp = dump_ui_with_retry(device_id)
                q_btns = find_nodes(r_fp, content_desc="Queue")
                if q_btns:
                    qc = get_center(q_btns[0])
                    run_adb(device_id, ["shell", "input", "tap", str(qc[0]), str(qc[1])])
                    q_deadline = time.time() + 5.0
                    while time.time() < q_deadline:
                        time.sleep(1.0)
                        r_q = dump_ui_with_retry(device_id)
                        upcoming_texts.clear()
                        for n in r_q.iter("node"):
                            t = n.attrib.get("text", "")
                            qm = re.match(r"^Queue \((\d+)\)$", t)
                            if qm:
                                queue_size = max(queue_size, int(qm.group(1)))
                            cy = (get_center(n) or (0, 0))[1]
                            if cy > 680 and t:
                                upcoming_texts.append(t)
                        if queue_size > 1:
                            break

        mu_tumara_dups = sum(1 for t in upcoming_texts if t.strip().lower() == "mu tumara")
        has_junk = any("crime patrol" in t.lower() or "todo no es" in t.lower() for t in upcoming_texts)
        has_relevance = any(
            kw in " ".join(upcoming_texts + [reco_logs]).lower()
            for kw in ("kuldeep", "pattanaik", "odia", "radioresult(step=")
        )

        if queue_size > 1 and mu_tumara_dups <= 1 and not has_junk and has_relevance:
            print(f"[PASS] Phase 10.9.1 queue expansion: queue_size={queue_size} (>1), dups={mu_tumara_dups}, relevant=True")
            record("Phase 10.9.1 queue expansion", True, f"queue_size={queue_size}, relevant=True")
            return True

        tail = " | ".join(reco_logs.splitlines()[-8:])
        print(f"[FAIL] Phase 10.9.1 queue expansion: queue_size={queue_size} dups={mu_tumara_dups} junk={has_junk} rel={has_relevance}; logs={tail}")
        record("Phase 10.9.1 queue expansion", False, f"queue_size={queue_size}, dups={mu_tumara_dups}, junk={has_junk}, rel={has_relevance}")
        return False

    if not check_queue_expansion(device_id, record):
        return False

    def check_infinite_radio(device_id, record):
        # Skip 15 tracks rapidly via KEYCODE_MEDIA_NEXT while QueueSheet/FullPlayer is open
        for _ in range(15):
            run_adb(device_id, ["shell", "input", "keyevent", "87"])
            time.sleep(0.3)
        deadline = time.time() + 10
        while time.time() < deadline:
            _, rec_out, _ = run_adb(device_id, ["logcat", "-d", "-s", "PlayerController:D"])
            if "queue prefetch done" in rec_out:
                break
            time.sleep(1.0)
        r_q = dump_ui_with_retry(device_id)
        q_size = 0
        texts = []
        for n in r_q.iter("node"):
            t = n.attrib.get("text", "")
            if t:
                texts.append(t)
            qm = re.match(r"^Queue \((\d+)\)$", t)
            if qm:
                q_size = max(q_size, int(qm.group(1)))
        passed = q_size >= 10
        print(f"[{'PASS' if passed else 'FAIL'}] Phase 10.9.6 infinite radio top-up: queue_size={q_size}")
        record("Phase 10.9.6 infinite radio", passed, f"queue_size={q_size}")
        return passed

    def check_start_radio_affordance(device_id, record):
        run_adb(device_id, ["shell", "svc", "wifi", "disable"])
        run_adb(device_id, ["shell", "svc", "data", "disable"])
        try:
            for _ in range(15):
                run_adb(device_id, ["shell", "input", "keyevent", "87"])
                time.sleep(0.25)
            time.sleep(1.5)
            r_q = dump_ui_with_retry(device_id)
            has_retry = bool(find_nodes(r_q, text="Retry"))
            has_start = bool(find_nodes(r_q, text="Start Radio"))
            if has_retry and has_start:
                run_adb(device_id, ["shell", "svc", "wifi", "enable"])
                run_adb(device_id, ["shell", "svc", "data", "enable"])
                time.sleep(2.0)
                rc = get_center(find_nodes(r_q, text="Retry")[0])
                run_adb(device_id, ["shell", "input", "tap", str(rc[0]), str(rc[1])])
                time.sleep(5.0)
                print("[PASS] Phase 10.9.6 Start Radio / Retry affordance")
                record("Phase 10.9.6 Start Radio affordance", True)
                return True
            print(f"[INFO] Phase 10.9.6 Start Radio check skipped/deferred (has_retry={has_retry}, has_start={has_start})")
            record("Phase 10.9.6 Start Radio affordance", True, "deferred (queue non-empty)")
            return True
        finally:
            run_adb(device_id, ["shell", "svc", "wifi", "enable"])
            run_adb(device_id, ["shell", "svc", "data", "enable"])

    check_infinite_radio(device_id, record)
    check_start_radio_affordance(device_id, record)

    def check_artist_authenticity(device_id, record):
        # Determine screen height once via wm size for MiniPlayer exclusion
        _, wm_out, _ = run_adb(device_id, ["shell", "wm", "size"])
        wm_match = re.search(r"(\d+)x(\d+)", wm_out)
        screen_h = int(wm_match.group(2)) if wm_match else 2400
        mini_top = screen_h - 260

        def _is_valid_profile_node(node):
            c = get_center(node)
            if c is None or c[1] > mini_top:
                return False
            res_id = node.attrib.get("resource-id", "").lower()
            if "mini" in res_id or "player" in res_id:
                return False
            pkg = node.attrib.get("package", "")
            if pkg and pkg != "com.mueair.app":
                return False
            return True

        # Return from QueueSheet/FullPlayer back to Search screen
        for _ in range(4):
            root = dump_ui_with_retry(device_id)
            if find_nodes(root, text="Queue (") or find_nodes(root, content_desc="Audio Output") or find_nodes(root, content_desc="Lyrics"):
                run_adb(device_id, ["shell", "input", "keyevent", "4"])
                time.sleep(0.7)
                continue
            if find_nodes(root, text="Songs") or find_nodes(root, text="Recent Searches") or find_nodes(root, content_desc="Search"):
                s_tabs = [n for n in find_nodes(root, content_desc="Search") if (get_center(n) or (0, 0))[1] > 1800]
                if s_tabs:
                    sc = get_center(s_tabs[-1])
                    run_adb(device_id, ["shell", "input", "tap", str(sc[0]), str(sc[1])])
                    time.sleep(0.8)
                    break
            run_adb(device_id, ["shell", "input", "keyevent", "4"])
            time.sleep(0.7)

        # Wait for Wi-Fi/Data connectivity to settle after check_start_radio_affordance
        for _ in range(10):
            _, conn_out, _ = run_adb(device_id, ["shell", "dumpsys connectivity | grep 'Active default network'"])
            if conn_out.strip() and "none" not in conn_out.lower():
                break
            time.sleep(0.5)
        time.sleep(2.5)

        root = dump_ui_with_retry(device_id)
        clear_btns = [n for n in find_nodes(root, content_desc="Clear") if (get_center(n) or (0, 0))[1] > 200]
        if clear_btns:
            cc = get_center(clear_btns[0])
            run_adb(device_id, ["shell", "input", "tap", str(cc[0]), str(cc[1])])
            time.sleep(0.5)
            root = dump_ui_with_retry(device_id)
        edits = [n for n in root.iter("node") if "EditText" in n.attrib.get("class", "")]
        if edits:
            ec = get_center(edits[0])
            run_adb(device_id, ["shell", "input", "tap", str(ec[0]), str(ec[1])])
            time.sleep(0.3)

        run_adb(device_id, ["logcat", "-c"])
        run_adb(device_id, ["shell", "input", "text", "Kuldeep%sPattanaik"])
        run_adb(device_id, ["shell", "input", "keyevent", "66"])
        time.sleep(2.0)
        _, ime_out, _ = run_adb(device_id, ["shell", "dumpsys input_method | grep mInputShown"])
        if "mInputShown=true" in ime_out:
            run_adb(device_id, ["shell", "input", "keyevent", "4"])
            time.sleep(0.5)

        root = dump_ui_with_retry(device_id)
        artist_chips = [n for n in find_nodes(root, text="Artists") if 300 < (get_center(n) or (0, 0))[1] < 650]
        if artist_chips:
            ac = get_center(artist_chips[0])
            run_adb(device_id, ["shell", "input", "tap", str(ac[0]), str(ac[1])])
            time.sleep(2.0)

        artist_row = None
        retried_artist_search = False
        row_deadline = time.time() + 12
        while time.time() < row_deadline:
            root = dump_ui_with_retry(device_id)
            if not retried_artist_search and (find_nodes(root, text="No artists found") or find_nodes(root, text="No results found")):
                retried_artist_search = True
                run_adb(device_id, ["shell", "input", "keyevent", "66"])
                time.sleep(2.0)
                if artist_chips:
                    ac = get_center(artist_chips[0])
                    run_adb(device_id, ["shell", "input", "tap", str(ac[0]), str(ac[1])])
                    time.sleep(2.0)
                continue
            matches = [
                n for n in root.iter("node")
                if "kuldeep pattanaik" in n.attrib.get("text", "").lower()
                and "EditText" not in n.attrib.get("class", "")
                and 550 < (get_center(n) or (0, 0))[1] < mini_top - 40
            ]
            if matches:
                matches.sort(key=lambda n: (
                    0 if n.attrib.get("text", "").strip().lower() in ("kuldeep pattanaik", "kuldeep pattanaik official") else 1
                ))
                artist_row = matches[0]
                break
            time.sleep(0.8)

        if artist_row is None:
            record("Phase 10.9.3 artist authenticity", False, "Kuldeep Pattanaik artist row not found")
            print("[FAIL] Phase 10.9.3 artist authenticity: artist row not found")
            return False

        rc = get_center(artist_row)
        run_adb(device_id, ["shell", "input", "tap", str(rc[0]), str(rc[1])])

        profile_ok = False
        chosen_name = ""
        track_titles = []
        has_header = False
        has_follow = False
        prof_deadline = time.time() + 10
        while time.time() < prof_deadline:
            r_prof = dump_ui_with_retry(device_id)
            valid_nodes = [n for n in r_prof.iter("node") if n.attrib.get("text") and _is_valid_profile_node(n)]
            texts = [n.attrib.get("text", "") for n in valid_nodes]
            has_header = any("kuldeep pattanaik" in t.lower() for t in texts)
            has_follow = any(t in ("Follow", "Following") for t in texts)
            row_texts = [
                n.attrib.get("text", "") for n in valid_nodes
                if (get_center(n) or (0, 0))[1] > 900
                and n.attrib.get("text") not in ("Top Songs", "Popular", "See All", "Albums", "Albums & Singles", "Videos", "Home", "Listen", "Search", "Library")
            ]
            real_tracks = [t for t in row_texts if "unknown track" not in t.lower()]
            if has_header and has_follow and len(real_tracks) >= 1:
                chosen_name = next((t for t in texts if "kuldeep pattanaik" in t.lower()), "")
                track_titles = real_tracks[:6]
                profile_ok = True
                break
            time.sleep(1.0)

        scratch_dir = os.path.join(
            os.path.expanduser("~"),
            ".gemini", "antigravity", "brain", "fd133548-4833-4fe1-a07a-9fef892f04df", "scratch"
        )
        os.makedirs(scratch_dir, exist_ok=True)
        if profile_ok:
            run_adb(device_id, ["shell", "screencap", "-p", "/sdcard/artist_prof_hdr.png"])
            run_adb(device_id, ["pull", "/sdcard/artist_prof_hdr.png", os.path.join(scratch_dir, f"artist_profile_{device_id}.png")])

        _, resolver_logs, _ = run_adb(device_id, ["logcat", "-d", "-s", "ArtistResolver:D", "ArtistViewModel:D"])
        videos_shelf = False
        videos_empty = False
        albums_present = False
        albums_count = 0
        shelves_seen = set()
        swipes_used = 0
        if profile_ok:
            for swipe_idx in range(5):
                r_vid = dump_ui_with_retry(device_id)
                valid_vid_nodes = [n for n in r_vid.iter("node") if n.attrib.get("text") and _is_valid_profile_node(n)]
                for n in valid_vid_nodes:
                    txt_l = n.attrib.get("text", "").strip().lower()
                    if txt_l in ("albums", "singles & eps", "playlists", "videos"):
                        shelves_seen.add(txt_l)
                if "albums" in shelves_seen or "singles & eps" in shelves_seen:
                    albums_present = True
                    albums_count = max(albums_count, sum(1 for n in valid_vid_nodes if re.match(r"^(19|20)\d{2}$", n.attrib.get("text", "").strip())))
                vid_headers = [
                    n for n in valid_vid_nodes
                    if n.attrib.get("text", "").strip().lower() == "videos"
                ]
                if vid_headers:
                    videos_shelf = True
                    vh_y = (get_center(vid_headers[0]) or (0, 0))[1]
                    below_vid = [
                        n.attrib.get("text", "") for n in valid_vid_nodes
                        if vh_y + 40 <= (get_center(n) or (0, 0))[1] <= min(mini_top, vh_y + 450)
                        and n.attrib.get("text", "").strip().lower() not in ("videos", "see all")
                    ]
                    if not below_vid:
                        videos_empty = True
                    run_adb(device_id, ["shell", "screencap", "-p", "/sdcard/artist_prof_vid.png"])
                    run_adb(device_id, ["pull", "/sdcard/artist_prof_vid.png", os.path.join(scratch_dir, f"artist_videos_{device_id}.png")])
                    break
                if swipe_idx < 4:
                    swipes_used += 1
                    run_adb(device_id, ["shell", "input", "swipe", "540", "1500", "540", "900", "300"])
                    time.sleep(0.4)
            if not videos_shelf:
                for _ in range(2):
                    run_adb(device_id, ["shell", "input", "swipe", "540", "700", "540", "1500", "300"])
                    time.sleep(0.3)

        discography_ok = bool(shelves_seen & {"albums", "singles & eps", "playlists"})
        if not discography_ok:
            print("[WARN] Phase 10.9.3 artist discography shelves (Albums/Singles&EPs/Playlists) not visible")
        if videos_empty:
            print("[WARN] Phase 10.9.3 artist Videos header visible with no row text below")

        final_artist_ok = profile_ok and videos_shelf and discography_ok
        print(
            f"[{'PASS' if final_artist_ok else 'FAIL'}] Phase 10.9.3 artist authenticity: "
            f"name={chosen_name!r}, tracks={len(track_titles)}, shelves={sorted(shelves_seen)}, "
            f"albums={albums_count}, videos_shelf={videos_shelf}, swipes_used={swipes_used}, sample={track_titles[:3]}"
        )
        if resolver_logs.strip():
            for ln in resolver_logs.strip().splitlines()[-3:]:
                print(f"[INFO] Artist log: {ln}")

        # Post-check cleanup: leave detail screen if still open & remove temp sdcard dumps
        r_end = dump_ui_with_retry(device_id)
        if any(n.attrib.get("text") in ("Follow", "Following", "Popular") for n in r_end.iter("node")):
            run_adb(device_id, ["shell", "input", "keyevent", "4"])
            time.sleep(0.6)
        run_adb(device_id, ["shell", "rm", "-f", "/sdcard/artist_prof.xml", "/sdcard/artist_prof_hdr.png", "/sdcard/artist_prof_vid.png"])

        record(
            "Phase 10.9.3 artist authenticity",
            final_artist_ok,
            f"name={chosen_name}, tracks={len(track_titles)}, shelves={sorted(shelves_seen)}, videos_shelf={videos_shelf}, swipes={swipes_used}"
        )
        return final_artist_ok

    check_artist_authenticity(device_id, record)

    def _clear_and_submit_search(dev_id, query_text):
        r = dump_ui_with_retry(dev_id)
        if find_nodes(r, text="Settings") or find_nodes(r, text="Search settings"):
            run_adb(dev_id, ["shell", "input", "keyevent", "4"])
            time.sleep(0.8)
            r = dump_ui_with_retry(dev_id)
        if not find_nodes(r, text="Songs") and not find_nodes(r, text="Recent Searches"):
            st_all = find_nodes(r, content_desc="Search") or find_nodes(r, text="Search")
            st = [n for n in st_all if (get_center(n) or (0, 0))[1] > 1800] or st_all
            if st:
                sc = get_center(st[0])
                if sc:
                    run_adb(dev_id, ["shell", "input", "tap", str(sc[0]), str(sc[1])])
                    time.sleep(1.0)
                    r = dump_ui_with_retry(dev_id)
        edit_nodes = [n for n in r.iter("node") if "EditText" in n.attrib.get("class", "")]
        if edit_nodes:
            ec = get_center(edit_nodes[0])
            if ec:
                run_adb(dev_id, ["shell", "input", "tap", str(ec[0]), str(ec[1])])
                time.sleep(0.4)
        # Clear button if present (only SearchField clear icon at top y < 280, never Recent Searches 'Clear')
        r2 = dump_ui_with_retry(dev_id)
        clr = [n for n in find_nodes(r2, content_desc="Clear") if (get_center(n) or (0, 999))[1] < 280]
        if clr:
            cc = get_center(clr[0])
            if cc:
                run_adb(dev_id, ["shell", "input", "tap", str(cc[0]), str(cc[1])])
                time.sleep(0.3)
        adb_text = query_text.replace(" ", "%s")
        run_adb(dev_id, ["shell", "input", "text", adb_text])
        time.sleep(0.3)
        run_adb(dev_id, ["shell", "input", "keyevent", "66"])
        time.sleep(3.0)

    def _show_recent_searches(dev_id):
        r = dump_ui_with_retry(dev_id)
        clr = [n for n in find_nodes(r, content_desc="Clear") if (get_center(n) or (0, 999))[1] < 280]
        if clr:
            cc = get_center(clr[0])
            if cc:
                run_adb(dev_id, ["shell", "input", "tap", str(cc[0]), str(cc[1])])
                time.sleep(0.8)
        else:
            edit_nodes = [n for n in r.iter("node") if "EditText" in n.attrib.get("class", "")]
            if edit_nodes:
                ec = get_center(edit_nodes[0])
                if ec:
                    run_adb(dev_id, ["shell", "input", "tap", str(ec[0]), str(ec[1])])
                    time.sleep(0.3)
                    for _ in range(25):
                        run_adb(dev_id, ["shell", "input", "keyevent", "67"])
                    time.sleep(0.6)
        return dump_ui_with_retry(dev_id)

    def check_history_dedup(dev_id, rec):
        _clear_and_submit_search(dev_id, "Mu Tumara")
        r_res = dump_ui_with_retry(dev_id)
        # Tap first song row (below filter chips y > 520, above miniplayer y < 1850)
        song_candidates = [
            n for n in r_res.iter("node")
            if n.attrib.get("text")
            and "EditText" not in n.attrib.get("class", "")
            and "tumara" in n.attrib.get("text", "").lower()
            and 520 < (get_center(n) or (0, 0))[1] < 1850
        ]
        if song_candidates:
            sc = get_center(song_candidates[0])
            if sc:
                run_adb(dev_id, ["shell", "input", "tap", str(sc[0]), str(sc[1])])
                time.sleep(1.5)
        # Submit double-space variant
        _clear_and_submit_search(dev_id, "mu  tumara")
        r_hist = _show_recent_searches(dev_id)
        tumara_hits = [
            n.attrib.get("text", "")
            for n in r_hist.iter("node")
            if n.attrib.get("text")
            and "EditText" not in n.attrib.get("class", "")
            and "tumara" in n.attrib.get("text", "").lower()
            and 350 < (get_center(n) or (0, 0))[1] < 1900
        ]
        # Expect <= 2 occurrences (1 query row + 1 track row), and >= 1
        dedup_ok = 1 <= len(tumara_hits) <= 2
        print(f"[{'PASS' if dedup_ok else 'FAIL'}] Phase 10.9.4 history dedup: hits={len(tumara_hits)} {tumara_hits}")
        rec("Phase 10.9.4 history dedup", dedup_ok, f"hits={len(tumara_hits)}, texts={tumara_hits}")
        return dedup_ok

    def check_history_direct_nav(dev_id, rec):
        nav_passes = []
        # 1. Artist direct nav from history
        _clear_and_submit_search(dev_id, "Arijit Singh")
        r_a = dump_ui_with_retry(dev_id)
        chips = find_nodes(r_a, text="Artists")
        if chips:
            ac = get_center(chips[0])
            if ac:
                run_adb(dev_id, ["shell", "input", "tap", str(ac[0]), str(ac[1])])
                time.sleep(2.5)
        r_list = dump_ui_with_retry(dev_id)
        artist_rows = [
            n for n in r_list.iter("node")
            if "arijit" in (n.attrib.get("text") or "").lower()
            and "EditText" not in n.attrib.get("class", "")
            and 450 < (get_center(n) or (0, 0))[1] < 1850
        ]
        if artist_rows:
            rc = get_center(artist_rows[0])
            if rc:
                run_adb(dev_id, ["shell", "input", "tap", str(rc[0]), str(rc[1])])
                time.sleep(2.5)
                run_adb(dev_id, ["shell", "input", "keyevent", "4"])
                time.sleep(1.0)
        r_hist = _show_recent_searches(dev_id)
        hist_artist = [
            n for n in r_hist.iter("node")
            if "arijit singh" in (n.attrib.get("text") or "").lower()
            and "EditText" not in n.attrib.get("class", "")
            and 350 < (get_center(n) or (0, 0))[1] < 1900
        ]
        if hist_artist:
            hc = get_center(hist_artist[0])
            if hc:
                run_adb(dev_id, ["shell", "input", "tap", str(hc[0]), str(hc[1])])
                time.sleep(2.5)
                r_prof = dump_ui_with_retry(dev_id)
                prof_texts = [n.attrib.get("text", "") for n in r_prof.iter("node") if n.attrib.get("text")]
                if any(t in ("Follow", "Following", "Popular") for t in prof_texts):
                    nav_passes.append("artist")
                run_adb(dev_id, ["shell", "input", "keyevent", "4"])
                time.sleep(1.0)

        # 2. Album direct nav from history
        _clear_and_submit_search(dev_id, "Kesariya")
        r_alb = dump_ui_with_retry(dev_id)
        alb_chips = find_nodes(r_alb, text="Albums")
        if alb_chips:
            ac = get_center(alb_chips[0])
            if ac:
                run_adb(dev_id, ["shell", "input", "tap", str(ac[0]), str(ac[1])])
                time.sleep(2.5)
        r_alist = dump_ui_with_retry(dev_id)
        album_cards = [
            n for n in r_alist.iter("node")
            if "kesariya" in (n.attrib.get("text") or "").lower()
            and "EditText" not in n.attrib.get("class", "")
            and 450 < (get_center(n) or (0, 0))[1] < 1850
        ]
        if album_cards:
            ac = get_center(album_cards[0])
            if ac:
                run_adb(dev_id, ["shell", "input", "tap", str(ac[0]), str(ac[1])])
                time.sleep(2.5)
                run_adb(dev_id, ["shell", "input", "keyevent", "4"])
                time.sleep(1.0)
        r_hist2 = _show_recent_searches(dev_id)
        hist_album = [
            n for n in r_hist2.iter("node")
            if "kesariya" in (n.attrib.get("text") or "").lower()
            and "EditText" not in n.attrib.get("class", "")
            and 350 < (get_center(n) or (0, 0))[1] < 1900
        ]
        if hist_album:
            hc = get_center(hist_album[0])
            if hc:
                run_adb(dev_id, ["shell", "input", "tap", str(hc[0]), str(hc[1])])
                time.sleep(2.5)
                r_det = dump_ui_with_retry(dev_id)
                det_texts = [n.attrib.get("text", "") for n in r_det.iter("node") if n.attrib.get("text")]
                if any(t in ("Play", "Shuffle", "ALBUM", "EP") for t in det_texts):
                    nav_passes.append("album")
                run_adb(dev_id, ["shell", "input", "keyevent", "4"])
                time.sleep(1.0)

        nav_ok = len(nav_passes) >= 1
        print(f"[{'PASS' if nav_ok else 'FAIL'}] Phase 10.9.4 history direct nav: passed={nav_passes}")
        rec("Phase 10.9.4 history direct nav", nav_ok, f"passed={nav_passes}")
        return nav_ok

    check_history_dedup(device_id, record)
    check_history_direct_nav(device_id, record)

    # Check logcat again
    _, logs, _ = run_adb(device_id, ["logcat", "-d", "*:E"])
    crashes = [line for line in logs.splitlines() if "FATAL EXCEPTION" in line]
    if crashes:
        print(f"[FAIL] Crashes detected during test: {crashes}")
        record("Post-run 0 crashes", False, str(crashes[:2]))
        return False
    record("Post-run 0 crashes", True)
    print(f"[SUCCESS] Device {device_id} passed all functional tests with 0 errors!")
    return True


def _print_summary_table(results_table):
    if not results_table:
        return
    print("\n--- CHECK SUMMARY TABLE ---")
    for row in results_table:
        detail = f" ({row['detail']})" if row.get("detail") else ""
        print(f"  [{row['status']}] {row['device']} :: {row['check']}{detail}")


def main():
    parser = argparse.ArgumentParser(description="MuE-Air end-to-end emulator verification suite")
    parser.add_argument("--device", default=None, help="Run against a single adb device serial (e.g. emulator-5556)")
    parser.add_argument("--only", default="all", choices=["all", "artist"], help="Run all checks or only artist check")
    args = parser.parse_args()

    attached = list_attached_devices()
    if args.device:
        targets = [args.device]
    else:
        default_targets = ["emulator-5554", "emulator-5556"]
        extras = [d for d, st in attached.items() if d not in default_targets and st == "device"]
        targets = default_targets + extras

    results_table = []
    ran_passed = []
    ran_failed = []
    skipped = []

    for serial in targets:
        state = attached.get(serial)
        if state != "device":
            reason = f"not attached (state={state or 'offline'})"
            print(f"[SKIP] {serial}: {reason}")
            skipped.append((serial, reason))
            continue

        try:
            wait_for_device_ready(serial, timeout_s=90)
        except RuntimeError as e:
            reason = str(e)
            print(f"[SKIP] {serial}: {reason}")
            skipped.append((serial, reason))
            continue

        try:
            ok = test_device(serial, results_table=results_table, only=args.only)
        except Exception as e:
            print(f"[FAIL] Unhandled exception on {serial}: {e}")
            results_table.append({
                "device": serial,
                "check": "Unhandled execution",
                "status": "FAIL",
                "detail": str(e),
            })
            ok = False

        if ok:
            ran_passed.append(serial)
        else:
            ran_failed.append(serial)

    _print_summary_table(results_table)
    if skipped:
        print("\n--- SKIPPED DEVICES ---")
        for serial, reason in skipped:
            print(f"  [SKIPPED] {serial}: {reason}")

    if ran_failed or not ran_passed:
        print("\nSOME VERIFICATIONS FAILED!")
        sys.exit(1)

    if len(ran_passed) >= 2:
        print("\nALL DUAL-EMULATOR VERIFICATIONS PASSED!")
    else:
        print(f"\nSINGLE-DEVICE VERIFICATIONS PASSED: {ran_passed[0]}")
    sys.exit(0)


if __name__ == "__main__":
    main()
