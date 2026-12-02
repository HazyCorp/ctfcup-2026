"""HTTP client and put/get logic for the WATERCHIP checker.

The flag is stored in the ``recoveryKey`` field of a water chip. put creates
a fresh operator with a fully activated chip; get logs back in and reads the
flag through the owner's maintenance view.
"""
import random
import string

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
    suffix = "".join(random.choices(string.ascii_lowercase + string.digits, k=12))
    return f"op_{suffix}", f"pw-{suffix}-wtr"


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


# -- composite flows ---------------------------------------------------------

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

    # logout invalidates the session
    logout(base, s_a, token_a)
    r = _ANON.get(f"{base}/api/operators/me", headers=_auth(token_a), timeout=TIMEOUT)
    if r.status_code != 401:
        raise ContractError(f"token still valid after logout: got {r.status_code}")
