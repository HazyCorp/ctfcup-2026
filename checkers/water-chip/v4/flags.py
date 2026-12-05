"""HTTP client and put/get logic for the WATERCHIP checker.

The flag is stored in the ``recoveryKey`` field of a water chip. put creates
a fresh operator with a fully activated chip; get logs back in and reads the
flag through the owner's maintenance view. The check scenario covers only the
v4 functionality: chip registration must synchronously produce exactly one
``{serial}.log`` diagnostic export that the owner can list and download,
while other operators get a 404.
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
    """v4-focused legitimate scenario: the automatic diagnostic exports.
    Raises ContractError (or AssertionError) on any failure."""
    health(base)

    # anonymous access to the exports API is rejected
    r = _ANON.get(f"{base}/api/exports", timeout=TIMEOUT)
    if r.status_code != 401:
        raise ContractError(f"anonymous /api/exports: expected 401, got {r.status_code}")

    s_a, s_b = _session(), _session()
    ca, pa = _rand_operator()
    cb, pb = _rand_operator()
    token_a, _ = register(base, s_a, ca, pa)
    token_b, _ = register(base, s_b, cb, pb)

    # chip registration synchronously produces the diagnostic export
    canary = "canary-" + "".join(random.choices(string.ascii_lowercase + string.digits, k=20))
    chip = create_chip(base, s_a, token_a, canary)

    # v4 contract: list, metadata, download, content, access rules
    check_exports(base, s_a, token_a, s_b, token_b, chip, canary)
