# Developed by Alexander Bersenev from Hackerdom team, bay@hackerdom.ru

"""DNS records in DigitalOcean: the zone cloud.ctfcup.io stays there after the move of the VMs to Yandex Cloud
(teamN.<domain> -> public address of the team router). The DNS part of the former do_api.py."""

import json
import sys
import time

import requests

VERBOSE = True
HTTP_TIMEOUT = (10, 60)


def log(*params):
    if VERBOSE:
        print(*params, file=sys.stderr)


def call_do_api(token, method, endpoint, data=None):
    headers = {
        "Content-Type": "application/json",
        "Authorization": "Bearer %s" % token,
    }

    resp = requests.request(method, endpoint, headers=headers, data=data, timeout=HTTP_TIMEOUT)
    if not str(resp.status_code).startswith("2"):
        log(resp.status_code, resp.headers, resp.text)
        raise Exception("bad status code %d" % resp.status_code)

    if not resp.text:
        return {}

    return json.loads(resp.text)


def get_all_domain_records(token, domain, attempts=5, timeout=20):
    records = {}
    url = ("https://api.digitalocean.com/v2/domains/" + domain +
           "/records?per_page=200")

    cur_attempt = 1

    while True:
        try:
            data = call_do_api(token, "get", url)
            for record in data["domain_records"]:
                records[record["id"]] = record

            if ("links" in data and "pages" in data["links"] and
                                    "next" in data["links"]["pages"]):
                url = data["links"]["pages"]["next"]
            else:
                break
        except Exception as e:
            log("get_all_domain_records trying again %s" % (e,))
            cur_attempt += 1
            if cur_attempt > attempts:
                return None  # do not return parts of the output
            time.sleep(timeout)

    return list(records.values())


def get_domain_ids_by_hostname(token, host_name, domain, print_warning_on_fail=False):
    ids = set()

    records = get_all_domain_records(token, domain)
    if records is None:
        return None

    for record in records:
        if record["type"] == "A" and record["name"] == host_name:
            ids.add(record['id'])

    if not ids:
        if print_warning_on_fail:
            log("failed to get domain ids by hostname", host_name)

    return ids


def create_domain_record(token, name, ip, domain, attempts=10, timeout=20):
    for i in range(attempts):
        try:
            data = json.dumps({
                "type": "A",
                "name": name,
                "data": ip,
                "ttl": 30
            })
            url = "https://api.digitalocean.com/v2/domains/%s/records" % domain
            call_do_api(token, "post", url, data)
            return True
        except Exception as e:
            log("create_domain_record trying again %s" % (e,))
        time.sleep(timeout)
    return None


def delete_domain_record(token, domain_id, domain, attempts=10, timeout=20):
    for i in range(attempts):
        try:
            log("deleting domain record %d" % domain_id)
            url = ("https://api.digitalocean.com/v2/domains" +
                   "/%s/records/%d" % (domain, domain_id))
            call_do_api(token, "delete", url)
            return True
        except Exception as e:
            log("delete_domain_record trying again %s" % (e,))
        time.sleep(timeout)
    return False
