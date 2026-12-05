"""HTTP client and put/get logic for the WATERCHIP checker.

The flag is stored in the ``recoveryKey`` field of a water chip. put creates
a fresh operator with a fully activated chip; get logs back in and reads the
flag through the owner's maintenance view. The v3 scenario also exercises
calibration profiles with a precompiled benign purification rule. The v4
scenario additionally checks the automatic diagnostic export files: chip
registration must produce exactly one ``{serial}.log`` export that the owner
can list and download, while other operators get a 404.
"""
import base64
import random
import string
from pathlib import Path

import requests
from requests.adapters import HTTPAdapter
from urllib3.util.retry import Retry

TIMEOUT = 8

CHIP_MODEL = "AQUAPUR_13"
CHIP_MODE = "CHARCOAL"
FIRMWARE_MODE = "REVERSE_OSMOSIS"


class ContractError(AssertionError):
    """The service violated the HTTP/JSON contract (mapped to MUMBLE)."""


def _rand_operator():
    login = "".join(random.choices(string.ascii_lowercase + string.digits, k=12))
    passwd = "".join(random.choices(string.ascii_lowercase + string.digits, k=12))
    return f"op_{login}", f"pw-{passwd}-wtr"


def _session():
    """Pooled keep-alive session. Retries only connection failures (the
    request was never sent), so non-idempotent POSTs are never replayed."""
    s = requests.Session()
    retry = Retry(total=3, connect=3, read=0, status=0, backoff_factor=0.2,
                  allowed_methods=False)
    adapter = HTTPAdapter(pool_connections=8, pool_maxsize=16, max_retries=retry)
    s.mount("http://", adapter)
    s.mount("https://", adapter)
    return s


_ANON = _session()


def _expect(resp, status, what):
    if resp.status_code != status:
        raise ContractError(f"{what}: expected HTTP {status}, got {resp.status_code}")
    try:
        return resp.json()
    except ValueError:
        raise ContractError(f"{what}: response is not JSON")


def _auth(token):
    return {"Authorization": f"Bearer {token}"}


# -- primitive calls ---------------------------------------------------------

def health(base):
    r = _ANON.get(f"{base}/health", timeout=TIMEOUT)
    body = _expect(r, 200, "health")
    if body.get("status") != "ok":
        raise ContractError("health: status field is not 'ok'")


def register(base, s, callsign, password):
    r = s.post(f"{base}/api/operators/register",
               json={"callsign": callsign, "password": password}, timeout=TIMEOUT)
    body = _expect(r, 201, "register")
    token = body.get("token")
    operator = body.get("operator") or {}
    if not token or not isinstance(operator.get("id"), int):
        raise ContractError("register: token or operator id missing")
    return token, operator


def login(base, s, callsign, password):
    r = s.post(f"{base}/api/operators/login",
               json={"callsign": callsign, "password": password}, timeout=TIMEOUT)
    body = _expect(r, 200, "login")
    token = body.get("token")
    if not token:
        raise ContractError("login: token missing")
    return token


def me(base, s, token):
    r = s.get(f"{base}/api/operators/me", headers=_auth(token), timeout=TIMEOUT)
    return _expect(r, 200, "me")


def logout(base, s, token):
    r = s.post(f"{base}/api/operators/logout", headers=_auth(token), timeout=TIMEOUT)
    if r.status_code != 204:
        raise ContractError(f"logout: expected HTTP 204, got {r.status_code}")


def create_station(base, s, token):
    r = s.post(f"{base}/api/stations", headers=_auth(token), json={
        "name": "Checker Waterworks",
        "region": "Northern Exclusion Zone",
        "intakeType": "GROUNDWATER",
        "reservoirCapacityLiters": 250000,
    }, timeout=TIMEOUT)
    body = _expect(r, 201, "create station")
    if not isinstance(body.get("id"), int):
        raise ContractError("create station: id missing")
    return body


def get_station(base, s, token, station_id):
    r = s.get(f"{base}/api/stations/{station_id}", headers=_auth(token), timeout=TIMEOUT)
    return _expect(r, 200, "get station")


def create_chip(base, s, token, recovery_key):
    r = s.post(f"{base}/api/chips", headers=_auth(token), json={
        "model": CHIP_MODEL,
        "settlement": "Vault 13",
        "purificationMode": CHIP_MODE,
        "recoveryKey": recovery_key,
    }, timeout=TIMEOUT)
    body = _expect(r, 201, "create chip")
    if not isinstance(body.get("id"), int) or not body.get("serial"):
        raise ContractError("create chip: id or serial missing")
    return body


def list_chips(base, s, token):
    r = s.get(f"{base}/api/chips", headers=_auth(token), timeout=TIMEOUT)
    body = _expect(r, 200, "list chips")
    if not isinstance(body, list):
        raise ContractError("list chips: response is not a list")
    return body


def list_firmware(base, s, token, model=None, mode=None):
    params = {}
    if model:
        params["model"] = model
    if mode:
        params["mode"] = mode
    r = s.get(f"{base}/api/firmware", headers=_auth(token), params=params, timeout=TIMEOUT)
    body = _expect(r, 200, "list firmware")
    if not isinstance(body, list):
        raise ContractError("list firmware: response is not a list")
    return body


def chip_view(base, s, token, chip_id, view):
    r = s.get(f"{base}/api/chips/{chip_id}", headers=_auth(token),
              params={"view": view}, timeout=TIMEOUT)
    return r


def assign_firmware(base, s, token, chip_id, firmware_id):
    r = s.post(f"{base}/api/chips/{chip_id}/firmware", headers=_auth(token),
               json={"firmwareId": firmware_id}, timeout=TIMEOUT)
    return _expect(r, 200, "assign firmware")


def install_chip(base, s, token, chip_id, station_id):
    r = s.post(f"{base}/api/chips/{chip_id}/install", headers=_auth(token),
               json={"stationId": station_id}, timeout=TIMEOUT)
    return _expect(r, 200, "install chip")


def activate_chip(base, s, token, chip_id):
    r = s.post(f"{base}/api/chips/{chip_id}/activate", headers=_auth(token), timeout=TIMEOUT)
    return _expect(r, 200, "activate chip")


def patch_chip(base, s, token, chip_id, fields):
    r = s.patch(f"{base}/api/chips/{chip_id}", headers=_auth(token), json=fields, timeout=TIMEOUT)
    return _expect(r, 200, "patch chip")


def run_diagnostics(base, s, token, chip_id, sample):
    r = s.post(f"{base}/api/chips/{chip_id}/diagnostics", headers=_auth(token),
               json=sample, timeout=TIMEOUT)
    return _expect(r, 201, "run diagnostics")


def diagnostics_history(base, s, token, chip_id):
    r = s.get(f"{base}/api/chips/{chip_id}/diagnostics", headers=_auth(token), timeout=TIMEOUT)
    body = _expect(r, 200, "diagnostics history")
    if not isinstance(body, list):
        raise ContractError("diagnostics history: response is not a list")
    return body


def get_report(base, s, token, report_id):
    r = s.get(f"{base}/api/diagnostics/{report_id}", headers=_auth(token), timeout=TIMEOUT)
    return _expect(r, 200, "get report")


def list_incidents(base, s, token, status=None):
    params = {"status": status} if status else {}
    r = s.get(f"{base}/api/incidents", headers=_auth(token), params=params, timeout=TIMEOUT)
    body = _expect(r, 200, "list incidents")
    if not isinstance(body, list):
        raise ContractError("list incidents: response is not a list")
    return body


def incident_action(base, s, token, incident_id, action, comment=None):
    payload = {"comment": comment} if comment else None
    r = s.post(f"{base}/api/incidents/{incident_id}/{action}", headers=_auth(token),
               json=payload, timeout=TIMEOUT)
    return _expect(r, 200, f"incident {action}")


def create_station_in_region(base, s, token, name, region):
    r = s.post(f"{base}/api/stations", headers=_auth(token), json={
        "name": name,
        "region": region,
        "intakeType": "GROUNDWATER",
        "reservoirCapacityLiters": 250000,
    }, timeout=TIMEOUT)
    body = _expect(r, 201, "create station")
    if not isinstance(body.get("id"), int):
        raise ContractError("create station: id missing")
    return body


def submit_telemetry(base, s, token, chip_id, comment, measured_at,
                     ph=7.12, turbidity=8.4, radiation=0.04, temperature=18.2):
    r = s.post(f"{base}/api/chips/{chip_id}/telemetry", headers=_auth(token), json={
        "ph": ph, "turbidity": turbidity, "radiation": radiation,
        "temperature": temperature, "comment": comment, "measuredAt": measured_at,
    }, timeout=TIMEOUT)
    body = _expect(r, 201, "submit telemetry")
    if not isinstance(body.get("id"), int) or body.get("comment") != comment:
        raise ContractError("submit telemetry: response content mismatch")
    _assert_no_recovery_key(body, "submit telemetry")
    return body


def telemetry_history(base, s, token, chip_id, params=None):
    r = s.get(f"{base}/api/chips/{chip_id}/telemetry", headers=_auth(token),
              params=params or {}, timeout=TIMEOUT)
    body = _expect(r, 200, "telemetry history")
    samples = body.get("samples")
    if not isinstance(samples, list):
        raise ContractError("telemetry history: samples is not a list")
    _assert_no_recovery_key(body, "telemetry history")
    return samples


def telemetry_search(base, s, token, q, params=None):
    merged = {"q": q}
    merged.update(params or {})
    r = s.get(f"{base}/api/telemetry/search", headers=_auth(token),
              params=merged, timeout=TIMEOUT)
    body = _expect(r, 200, "telemetry search")
    samples = body.get("samples")
    if not isinstance(samples, list):
        raise ContractError("telemetry search: samples is not a list")
    _assert_no_recovery_key(body, "telemetry search")
    return samples


def chip_status(base, s, token, chip_id):
    r = s.get(f"{base}/api/chips/{chip_id}/status", headers=_auth(token), timeout=TIMEOUT)
    body = _expect(r, 200, "chip status")
    _assert_no_recovery_key(body, "chip status")
    return body


def create_regional_report(base, s, token, station_id):
    r = s.post(f"{base}/api/reports/regional", headers=_auth(token),
               json={"stationId": station_id}, timeout=TIMEOUT)
    body = _expect(r, 201, "create regional report")
    if not isinstance(body.get("id"), int) or not isinstance(body.get("rows"), list):
        raise ContractError("create regional report: id or rows missing")
    _assert_no_recovery_key(body, "create regional report")
    return body


def list_regional_reports(base, s, token):
    r = s.get(f"{base}/api/reports/regional", headers=_auth(token), timeout=TIMEOUT)
    body = _expect(r, 200, "list regional reports")
    if not isinstance(body.get("reports"), list):
        raise ContractError("list regional reports: reports is not a list")
    return body["reports"]


def get_regional_report(base, s, token, report_id):
    r = s.get(f"{base}/api/reports/regional/{report_id}", headers=_auth(token), timeout=TIMEOUT)
    return r


def _benign_rule_b64():
    path = Path(__file__).resolve().parent / "resources" / "BenignPurificationRule.class"
    return base64.b64encode(path.read_bytes()).decode()


def create_calibration_profile(base, s, token, name, class_name, bytecode_b64):
    r = s.post(f"{base}/api/calibration-profiles", headers=_auth(token), json={
        "name": name, "className": class_name, "bytecode": bytecode_b64,
    }, timeout=TIMEOUT)
    body = _expect(r, 201, "create calibration profile")
    if not isinstance(body.get("id"), int):
        raise ContractError("create calibration profile: id missing")
    if "bytecode" in body:
        raise ContractError("create calibration profile: bytecode must not be returned")
    return body


def list_calibration_profiles(base, s, token):
    r = s.get(f"{base}/api/calibration-profiles", headers=_auth(token), timeout=TIMEOUT)
    body = _expect(r, 200, "list calibration profiles")
    if not isinstance(body, list):
        raise ContractError("list calibration profiles: response is not a list")
    for item in body:
        if "bytecode" in item:
            raise ContractError("list calibration profiles: bytecode must not be returned")
    return body


def evaluate_profile(base, s, token, profile_id, chip_serial):
    r = s.post(f"{base}/api/calibration-profiles/{profile_id}/evaluate",
               headers=_auth(token), json={"chipSerial": chip_serial}, timeout=TIMEOUT)
    body = _expect(r, 201, "evaluate calibration profile")
    if not isinstance(body.get("id"), int):
        raise ContractError("evaluate calibration profile: id missing")
    if "recoveryKey" in body or "bytecode" in body:
        raise ContractError("evaluate calibration profile: private fields leaked")
    return body


def list_calibration_reports(base, s, token, profile_id):
    r = s.get(f"{base}/api/calibration-profiles/{profile_id}/reports",
              headers=_auth(token), timeout=TIMEOUT)
    body = _expect(r, 200, "list calibration reports")
    reports = body.get("reports")
    if not isinstance(reports, list):
        raise ContractError("list calibration reports: reports is not a list")
    return reports


def get_calibration_report(base, s, token, report_id):
    r = s.get(f"{base}/api/calibration-reports/{report_id}",
              headers=_auth(token), timeout=TIMEOUT)
    return _expect(r, 200, "get calibration report")


def delete_calibration_profile(base, s, token, profile_id):
    r = s.delete(f"{base}/api/calibration-profiles/{profile_id}",
                 headers=_auth(token), timeout=TIMEOUT)
    if r.status_code != 204:
        raise ContractError(f"delete calibration profile: expected 204, got {r.status_code}")


def _expected_evaluation(ph, turbidity, radiation, temperature, mode):
    """Mirror of the deterministic telemetryd algorithm."""
    raw = 100 - abs(ph - 7.0) * 15 - turbidity * 5 - radiation * 100 \
        - max(0.0, temperature - 30) * 2
    quality = max(0, min(100, int(raw + 0.5)))
    wear = min(100, int(turbidity * 8 + radiation * 50 + 0.5))
    if quality < 40:
        status = "CRITICAL"
    elif quality < 75:
        status = "CONTAMINATED"
    else:
        status = "NORMAL"
    if quality < 40 or radiation > 0.1:
        risk = "HIGH"
    elif quality < 75 or turbidity > 5:
        risk = "MEDIUM"
    else:
        risk = "LOW"
    if radiation > 0.05:
        recommended = "MULTI_STAGE"
    elif turbidity > 5:
        recommended = "REVERSE_OSMOSIS"
    else:
        recommended = mode
    return {
        "qualityIndex": quality,
        "filterWearPercent": wear,
        "status": status,
        "failureRisk": risk,
        "recommendedMode": recommended,
    }


# -- composite flows ---------------------------------------------------------

def list_chip_exports(base, s, token, chip_id):
    r = s.get(f"{base}/api/chips/{chip_id}/exports", headers=_auth(token), timeout=TIMEOUT)
    body = _expect(r, 200, "list chip exports")
    entries = body.get("exports")
    if not isinstance(entries, list):
        raise ContractError("list chip exports: exports is not a list")
    for entry in entries:
        for key in entry:
            if "path" in key.lower() or "dir" in key.lower():
                raise ContractError(f"list chip exports: path-like field {key!r} leaked")
    return entries


def list_own_exports(base, s, token):
    r = s.get(f"{base}/api/exports", headers=_auth(token), timeout=TIMEOUT)
    body = _expect(r, 200, "list own exports")
    entries = body.get("exports")
    if not isinstance(entries, list):
        raise ContractError("list own exports: exports is not a list")
    return entries


def download_export(base, s, token, name):
    r = s.get(f"{base}/api/exports/download", headers=_auth(token),
              params={"name": name}, timeout=TIMEOUT)
    return r


def check_exports(base, s_a, token_a, s_b, token_b, chip, canary):
    """v4: the registration diagnostic export of a fresh chip."""
    serial = chip["serial"]
    expected_name = f"{serial}.log"

    entries = list_chip_exports(base, s_a, token_a, chip["id"])
    if [e.get("name") for e in entries] != [expected_name]:
        raise ContractError(f"chip exports: expected exactly [{expected_name}],"
                            f" got {[e.get('name') for e in entries]}")
    entry = entries[0]
    if entry.get("chipSerial") != serial:
        raise ContractError("chip export: chipSerial mismatch")
    if not isinstance(entry.get("size"), int) or entry["size"] <= 0:
        raise ContractError("chip export: size missing or not positive")
    if not entry.get("createdAt"):
        raise ContractError("chip export: createdAt missing")

    own = list_own_exports(base, s_a, token_a)
    if not any(e.get("name") == expected_name for e in own):
        raise ContractError("own exports list misses the chip export")

    r = download_export(base, s_a, token_a, expected_name)
    if r.status_code != 200:
        raise ContractError(f"download own export: expected HTTP 200, got {r.status_code}")
    content_type = r.headers.get("Content-Type", "")
    if not content_type.startswith("text/plain"):
        raise ContractError(f"download own export: unexpected Content-Type {content_type!r}")
    disposition = r.headers.get("Content-Disposition", "")
    if expected_name not in disposition:
        raise ContractError(f"download own export: unexpected Content-Disposition {disposition!r}")
    text = r.text
    if f"serial={serial}" not in text:
        raise ContractError("export content: serial line missing")
    if f"recoveryKey={canary}" not in text:
        raise ContractError("export content: owner recovery key missing")
    if "recoveryKey=REDACTED" in text:
        raise ContractError("export content: recovery key is redacted")

    # another operator cannot list the chip exports
    r = s_b.get(f"{base}/api/chips/{chip['id']}/exports", headers=_auth(token_b), timeout=TIMEOUT)
    if r.status_code != 404:
        raise ContractError(f"foreign chip exports: expected 404, got {r.status_code}")

    # a plain missing name in the own directory is a 404
    r = download_export(base, s_a, token_a, f"missing-{serial}.log")
    if r.status_code != 404:
        raise ContractError(f"missing export download: expected 404, got {r.status_code}")
    if r.headers.get("Content-Type", "").startswith("text/plain"):
        raise ContractError("missing export download: must not return file content")


def create_active_chip(base, s, token, recovery_key):
    """Station + chip + compatible firmware + install + activate."""
    station = create_station(base, s, token)
    chip = create_chip(base, s, token, recovery_key)
    firmware = list_firmware(base, s, token, model=CHIP_MODEL, mode=FIRMWARE_MODE)
    if not firmware:
        raise ContractError("no firmware compatible with the chip model and mode")
    firmware_id = firmware[0].get("id")
    if not isinstance(firmware_id, int):
        raise ContractError("firmware entry has no numeric id")
    assign_firmware(base, s, token, chip["id"], firmware_id)
    install_chip(base, s, token, chip["id"], station["id"])
    activate_chip(base, s, token, chip["id"])
    return {"station_id": station["id"], "chip_id": chip["id"], "serial": chip["serial"]}


def put_flag(base, flag):
    s = _session()
    callsign, password = _rand_operator()
    register(base, s, callsign, password)
    ids = create_active_chip(base, s, token=login(base, s, callsign, password), recovery_key=flag)

    token = login(base, s, callsign, password)
    maintenance = _expect(chip_view(base, s, token, ids["chip_id"], "maintenance"),
                          200, "own maintenance view")
    if maintenance.get("recoveryKey") != flag:
        raise ContractError("flag readback after put failed")

    public_locator = {
        "operator": callsign,
        "chip_id": ids["chip_id"],
        "serial": ids["serial"],
    }
    private_state = {
        "callsign": callsign,
        "password": password,
        "chip_id": ids["chip_id"],
        "serial": ids["serial"],
    }
    return public_locator, private_state


def get_flag(base, state, flag):
    """True if the flag is still in place. False if the chip or the flag is
    gone. Raises ContractError on contract violations."""
    s = _session()
    token = login(base, s, state["callsign"], state["password"])
    resp = chip_view(base, s, token, state["chip_id"], "maintenance")
    if resp.status_code == 404:
        return False
    body = _expect(resp, 200, "own maintenance view")
    if "recoveryKey" not in body:
        raise ContractError("maintenance view has no recoveryKey field")
    return body["recoveryKey"] == flag


def _assert_no_recovery_key(payload, what):
    if isinstance(payload, dict):
        if "recoveryKey" in payload:
            raise ContractError(f"{what}: recoveryKey must not be present")
        for value in payload.values():
            _assert_no_recovery_key(value, what)
    elif isinstance(payload, list):
        for item in payload:
            _assert_no_recovery_key(item, what)


def check_full(base):
    """Full legitimate scenario plus negative checks. Raises ContractError
    (or AssertionError) on any failure."""
    health(base)

    s_a, s_b = _session(), _session()
    ca, pa = _rand_operator()
    cb, pb = _rand_operator()

    # anonymous access is rejected
    r = _ANON.get(f"{base}/api/chips", timeout=TIMEOUT)
    if r.status_code != 401:
        raise ContractError(f"anonymous /api/chips: expected 401, got {r.status_code}")

    token_a, operator_a = register(base, s_a, ca, pa)
    token_b, _ = register(base, s_b, cb, pb)

    # repeated login works
    token_a2 = login(base, s_a, ca, pa)
    if token_a2 == token_a:
        raise ContractError("login returned the same token twice")
    me(base, s_a, token_a2)

    # wrong password is rejected
    r = _ANON.post(f"{base}/api/operators/login",
                   json={"callsign": ca, "password": "wrong-password"}, timeout=TIMEOUT)
    if r.status_code != 401:
        raise ContractError(f"wrong password login: expected 401, got {r.status_code}")

    # station: create and public read
    station = create_station(base, s_a, token_a)
    card = get_station(base, s_b, token_b, station["id"])
    if card.get("id") != station["id"] or (card.get("owner") or {}).get("callsign") != ca:
        raise ContractError("station card content mismatch")

    # chip + compatible firmware from the public catalog
    canary = "canary-" + "".join(random.choices(string.ascii_lowercase + string.digits, k=20))
    chip = create_chip(base, s_a, token_a, canary)
    chip_id = chip["id"]
    if chip.get("status") != "WAREHOUSE":
        raise ContractError("new chip is not in WAREHOUSE state")
    firmware = list_firmware(base, s_a, token_a, model=CHIP_MODEL, mode=FIRMWARE_MODE)
    if not firmware:
        raise ContractError("no compatible firmware in the catalog")
    assign_firmware(base, s_a, token_a, chip_id, firmware[0]["id"])

    # negative: incompatible firmware is a conflict
    other_firmware = list_firmware(base, s_a, token_a, model="MOLE_8")
    if not other_firmware:
        raise ContractError("firmware catalog has no MOLE_8 entries")
    r = s_a.post(f"{base}/api/chips/{chip_id}/firmware", headers=_auth(token_a),
                 json={"firmwareId": other_firmware[0]["id"]}, timeout=TIMEOUT)
    if r.status_code != 409:
        raise ContractError(f"incompatible firmware: expected 409, got {r.status_code}")

    # negative: activation without installation is a conflict
    r = s_a.post(f"{base}/api/chips/{chip_id}/activate", headers=_auth(token_a), timeout=TIMEOUT)
    if r.status_code != 409:
        raise ContractError(f"activation without install: expected 409, got {r.status_code}")

    install_chip(base, s_a, token_a, chip_id, station["id"])
    activated = activate_chip(base, s_a, token_a, chip_id)
    if activated.get("status") != "ACTIVE":
        raise ContractError("chip is not ACTIVE after activation")

    # own chip list
    own = list_chips(base, s_a, token_a)
    if not any(c.get("id") == chip_id for c in own):
        raise ContractError("own chip missing from /api/chips")
    _assert_no_recovery_key(own, "own chip list")

    # another operator sees summary and technical without the recovery key
    summary_resp = chip_view(base, s_b, token_b, chip_id, "summary")
    summary = _expect(summary_resp, 200, "foreign summary view")
    _assert_no_recovery_key(summary, "foreign summary view")
    technical = _expect(chip_view(base, s_b, token_b, chip_id, "technical"),
                        200, "foreign technical view")
    _assert_no_recovery_key(technical, "foreign technical view")

    # own maintenance view holds the canary
    maintenance = _expect(chip_view(base, s_a, token_a, chip_id, "maintenance"),
                          200, "own maintenance view")
    if maintenance.get("recoveryKey") != canary:
        raise ContractError("own maintenance view lost the recovery key")

    # ---- v4 scenario: automatic diagnostic export --------------------------
    check_exports(base, s_a, token_a, s_b, token_b, chip, canary)

    # settlement update
    updated = patch_chip(base, s_a, token_a, chip_id, {"settlement": "Vault 15"})
    if updated.get("settlement") != "Vault 15":
        raise ContractError("settlement update was not applied")

    # negative: foreign station modification is hidden
    r = s_b.patch(f"{base}/api/stations/{station['id']}", headers=_auth(token_b),
                  json={"name": "Hijacked"}, timeout=TIMEOUT)
    if r.status_code != 404:
        raise ContractError(f"foreign station patch: expected 404, got {r.status_code}")

    # diagnostics with a contaminated sample (deterministic result)
    sample = {"ph": 7.0, "turbidity": 8.4, "radiation": 0.04, "temperature": 18.2}
    run = run_diagnostics(base, s_a, token_a, chip_id, sample)
    report = run.get("report") or {}
    if report.get("status") != "CONTAMINATED":
        raise ContractError(f"diagnostic status: expected CONTAMINATED, got {report.get('status')}")
    if report.get("qualityIndex") != 54:
        raise ContractError(f"quality index: expected 54, got {report.get('qualityIndex')}")
    if report.get("filterWearPercent") != 69:
        raise ContractError(f"filter wear: expected 69, got {report.get('filterWearPercent')}")
    if report.get("recommendedMode") != "REVERSE_OSMOSIS":
        raise ContractError("recommended mode mismatch")
    _assert_no_recovery_key(run, "diagnostic run response")

    # report history and single report
    history = diagnostics_history(base, s_a, token_a, chip_id)
    if not any(rep.get("id") == report.get("id") for rep in history):
        raise ContractError("report missing from the chip history")
    single = get_report(base, s_a, token_a, report["id"])
    if single.get("qualityIndex") != 54:
        raise ContractError("single report content mismatch")

    # automatic incident
    incident = run.get("incident")
    if not incident:
        raise ContractError("contaminated sample did not create an incident")
    if incident.get("type") != "CONTAMINATION" or incident.get("status") != "OPEN":
        raise ContractError("incident type/status mismatch")
    open_incidents = list_incidents(base, s_a, token_a, status="OPEN")
    if not any(i.get("id") == incident["id"] for i in open_incidents):
        raise ContractError("incident missing from the OPEN list")

    acknowledged = incident_action(base, s_a, token_a, incident["id"], "acknowledge",
                                   comment="Filter crew dispatched")
    if acknowledged.get("status") != "ACKNOWLEDGED":
        raise ContractError("incident was not acknowledged")
    resolved = incident_action(base, s_a, token_a, incident["id"], "resolve",
                               comment="Filter replaced")
    if resolved.get("status") != "RESOLVED" or not resolved.get("resolvedAt"):
        raise ContractError("incident was not resolved")
    r = s_a.post(f"{base}/api/incidents/{incident['id']}/resolve", headers=_auth(token_a),
                 timeout=TIMEOUT)
    if r.status_code != 409:
        raise ContractError(f"double resolve: expected 409, got {r.status_code}")

    # ---- v2 scenario: telemetry, status, regional reports ------------------

    # telemetry samples with distinct timestamps and unique comments
    suffix = "".join(random.choices(string.ascii_lowercase + string.digits, k=10))
    comments = [f"reading-{tag}-{suffix}" for tag in ("alpha", "bravo", "charlie")]
    sample_params = {"ph": 7.12, "turbidity": 8.4, "radiation": 0.04, "temperature": 18.2}
    submit_telemetry(base, s_a, token_a, chip_id, comments[0], "2026-11-01T08:00:00Z",
                     **sample_params)
    submit_telemetry(base, s_a, token_a, chip_id, comments[1], "2026-11-01T12:00:00Z",
                     **sample_params)
    submit_telemetry(base, s_a, token_a, chip_id, comments[2], "2026-11-01T16:00:00Z",
                     **sample_params)

    # history is measured_at DESC
    history = telemetry_history(base, s_a, token_a, chip_id)
    got_comments = [item.get("comment") for item in history[:3]]
    if got_comments != [comments[2], comments[1], comments[0]]:
        raise ContractError(f"telemetry history order mismatch: {got_comments}")

    # inclusive from/to returns only the middle sample
    ranged = telemetry_history(base, s_a, token_a, chip_id, params={
        "from": "2026-11-01T10:00:00Z", "to": "2026-11-01T14:00:00Z"})
    if [item.get("comment") for item in ranged] != [comments[1]]:
        raise ContractError("telemetry history time filter mismatch")

    # inverted range is rejected
    r = s_a.get(f"{base}/api/chips/{chip_id}/telemetry", headers=_auth(token_a),
                params={"from": "2026-11-02T00:00:00Z", "to": "2026-11-01T00:00:00Z"},
                timeout=TIMEOUT)
    if r.status_code != 400:
        raise ContractError(f"inverted time range: expected 400, got {r.status_code}")

    # safe search finds the sample by a comment fragment
    found = telemetry_search(base, s_a, token_a, "bravo")
    if [item.get("comment") for item in found] != [comments[1]]:
        raise ContractError("telemetry search did not find the expected sample")

    # operator B submits telemetry with another unique comment
    chip_b = create_chip(base, s_b, token_b, "canary-b-" + suffix)
    firmware_b = list_firmware(base, s_b, token_b, model=CHIP_MODEL, mode=FIRMWARE_MODE)
    if not firmware_b:
        raise ContractError("no compatible firmware for operator B")
    station_b = create_station(base, s_b, token_b)
    assign_firmware(base, s_b, token_b, chip_b["id"], firmware_b[0]["id"])
    install_chip(base, s_b, token_b, chip_b["id"], station_b["id"])
    activate_chip(base, s_b, token_b, chip_b["id"])
    submit_telemetry(base, s_b, token_b, chip_b["id"], f"b-note-{suffix}",
                     "2026-11-01T09:00:00Z", **sample_params)

    # A's search never returns B's samples
    found_b = telemetry_search(base, s_a, token_a, "b-note")
    if found_b:
        raise ContractError("telemetry search leaked another operator's sample")

    # deterministic chip status evaluation
    status_body = chip_status(base, s_a, token_a, chip_id)
    latest = status_body.get("latestSample") or {}
    if latest.get("comment") != comments[2]:
        raise ContractError("chip status: latest sample mismatch")
    expected = _expected_evaluation(sample_params["ph"], sample_params["turbidity"],
                                    sample_params["radiation"], sample_params["temperature"],
                                    CHIP_MODE)
    evaluation = status_body.get("evaluation") or {}
    for field, want in expected.items():
        if evaluation.get(field) != want:
            raise ContractError(
                f"chip status evaluation: {field}: expected {want!r}, got {evaluation.get(field)!r}")

    # chip without samples still answers
    fresh_chip = create_chip(base, s_a, token_a, "canary-empty-" + suffix)
    empty_status = chip_status(base, s_a, token_a, fresh_chip["id"])
    if empty_status.get("latestSample") is not None or empty_status.get("evaluation") is not None:
        raise ContractError("chip status: expected null latestSample/evaluation")

    # regional report for A's station
    station_card = get_station(base, s_a, token_a, station["id"])
    region = station_card.get("region")
    report = create_regional_report(base, s_a, token_a, station["id"])
    if report.get("region") != region or report.get("sourceStationId") != station["id"]:
        raise ContractError("regional report metadata mismatch")
    rows = report.get("rows") or []
    control_rows = [row for row in rows if row.get("comment") == comments[2]]
    if len(control_rows) != 1:
        raise ContractError("regional report is missing the control sample")
    row = control_rows[0]
    if row.get("stationName") != station["name"] or row.get("chipSerial") != chip["serial"]:
        raise ContractError("regional report row content mismatch")
    if [r_.get("comment") for r_ in rows] != [comments[2], comments[1], comments[0]]:
        raise ContractError("regional report rows are not in measured_at DESC order")

    # list and full readback
    summaries = list_regional_reports(base, s_a, token_a)
    if not any(item.get("id") == report["id"] for item in summaries):
        raise ContractError("regional report missing from the list")
    full = _expect(get_regional_report(base, s_a, token_a, report["id"]),
                   200, "get regional report")
    if [item.get("comment") for item in full.get("rows", [])] != \
            [item.get("comment") for item in rows]:
        raise ContractError("regional report readback mismatch")

    # operator B cannot read A's report
    r = get_regional_report(base, s_b, token_b, report["id"])
    if r.status_code != 404:
        raise ContractError(f"foreign regional report: expected 404, got {r.status_code}")

    # foreign maintenance view is closed, summary/technical stay public
    r = chip_view(base, s_b, token_b, chip_id, "maintenance")
    if r.status_code != 404:
        raise ContractError(f"foreign maintenance view: expected 404, got {r.status_code}")

    # ---- v3 scenario: calibration profiles -------------------------------

    rule_b64 = _benign_rule_b64()

    # create the profile from a precompiled benign rule
    profile = create_calibration_profile(base, s_a, token_a, "benign-" + suffix,
                                         "BenignPurificationRule", rule_b64)
    profile_id = profile["id"]
    if profile.get("className") != "BenignPurificationRule":
        raise ContractError("calibration profile content mismatch")

    # the profile appears in the own list
    profiles = list_calibration_profiles(base, s_a, token_a)
    if not any(item.get("id") == profile_id for item in profiles):
        raise ContractError("calibration profile missing from the list")

    # evaluate against the own chip with telemetry
    report = evaluate_profile(base, s_a, token_a, profile_id, chip["serial"])
    if report.get("status") != "PURIFICATION_REQUIRED":
        raise ContractError(f"calibration status: {report.get('status')}")
    if report.get("diagnostic") != "turbidity=8.4":
        raise ContractError(f"calibration diagnostic: {report.get('diagnostic')}")
    if report.get("chipSerial") != chip["serial"]:
        raise ContractError("calibration report serial mismatch")

    # a chip without telemetry is evaluated with neutral values
    neutral = evaluate_profile(base, s_a, token_a, profile_id, fresh_chip["serial"])
    if neutral.get("diagnostic") != "turbidity=1.0":
        raise ContractError(f"neutral evaluation diagnostic: {neutral.get('diagnostic')}")

    # a profile may diagnose a foreign chip by its public serial
    cross = evaluate_profile(base, s_a, token_a, profile_id, chip_b["serial"])
    if cross.get("chipSerial") != chip_b["serial"]:
        raise ContractError("cross-operator evaluation mismatch")

    # report list and readback
    reports = list_calibration_reports(base, s_a, token_a, profile_id)
    if not any(item.get("id") == report["id"] for item in reports):
        raise ContractError("calibration report missing from the list")
    single = get_calibration_report(base, s_a, token_a, report["id"])
    if single.get("diagnostic") != report["diagnostic"]:
        raise ContractError("calibration report readback mismatch")

    # foreign access to profile and report is hidden
    r = s_b.get(f"{base}/api/calibration-profiles/{profile_id}",
                headers=_auth(token_b), timeout=TIMEOUT)
    if r.status_code != 404:
        raise ContractError(f"foreign calibration profile: expected 404, got {r.status_code}")
    r = s_b.get(f"{base}/api/calibration-reports/{report['id']}",
                headers=_auth(token_b), timeout=TIMEOUT)
    if r.status_code != 404:
        raise ContractError(f"foreign calibration report: expected 404, got {r.status_code}")

    # deletion removes the profile together with its reports
    delete_calibration_profile(base, s_a, token_a, profile_id)
    r = s_a.get(f"{base}/api/calibration-profiles/{profile_id}",
                headers=_auth(token_a), timeout=TIMEOUT)
    if r.status_code != 404:
        raise ContractError(f"deleted profile still readable: {r.status_code}")
    r = s_a.get(f"{base}/api/calibration-reports/{report['id']}",
                headers=_auth(token_a), timeout=TIMEOUT)
    if r.status_code != 404:
        raise ContractError(f"report survived profile deletion: {r.status_code}")

    # logout invalidates the session
    logout(base, s_a, token_a)
    r = _ANON.get(f"{base}/api/operators/me", headers=_auth(token_a), timeout=TIMEOUT)
    if r.status_code != 401:
        raise ContractError(f"token still valid after logout: got {r.status_code}")
