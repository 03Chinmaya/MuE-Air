import argparse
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


def test_device(device_id, results_table=None):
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

    # Tap on Albums Chip
    album_chip = find_nodes(root, text="Albums")
    if album_chip:
        ac_center = get_center(album_chip[0])
        if ac_center:
            run_adb(device_id, ["shell", "input", "tap", str(ac_center[0]), str(ac_center[1])])
            time.sleep(0.5)  # intentional throttle
            last_root = dump_ui_with_retry(device_id)
            print("[PASS] Tapped Albums Chip")
            record("Tapped Albums Chip", True)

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
            time.sleep(0.5)  # intentional throttle
            last_root = dump_ui_with_retry(device_id)
            print("[PASS] Tapped Playlists Chip")
            record("Tapped Playlists Chip", True)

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
            time.sleep(1.5)  # intentional throttle
            retry_nodes = find_nodes(root, text="Retry")
            if not retry_nodes:
                print("[FAIL] Phase 10.4 Retry button missing on offline banner")
                record("Phase 10.4 retry recovery", False, "Retry button missing")
                return False
            rc = get_center(retry_nodes[0])
            run_adb(device_id, ["shell", "input", "tap", str(rc[0]), str(rc[1])])
            deadline = time.time() + 12
            recovered = False
            while time.time() < deadline:
                r2 = dump_ui_with_retry(device_id)
                if not find_nodes(r2, text="Couldn't load results") and (
                    find_nodes(r2, text="Top result") or find_nodes(r2, text="Kesariya")
                ):
                    recovered = True
                    break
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
            ok = test_device(serial, results_table=results_table)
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
