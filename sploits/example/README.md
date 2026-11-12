# example — exploits (template for players)

One exploit per version of the `example` service, plus a runner that pulls flag
ids from the checksystem and submits the stolen flags. Standard library only.

| version | vuln | exploit |
|---|---|---|
| v1 | IDOR on `GET /api/notes/<id>` | register, read the victim's note by id |
| v2 | SQL injection in `GET /api/search?q=` | UNION-select the note body |
| v3 | predictable share token `md5(note_id)` | recompute the token, read `/api/shared/<token>` |
| v4 | path traversal in `GET /api/files/<name>` | `../<user>/<note_id>.txt` |

## One target

```
v1/exploit.py <host> '<public_flag_id>'
```

`<host>` is the team's service host (e.g. `10.60.5.3`), the service port is 8080.
`<public_flag_id>` is the JSON from `/flag_ids`, e.g. `{"user":"u_ab12","note_id":7}`.
Each exploit exposes `steal(host, public_flag_id) -> [flags]`, reused by the runner.

## Whole round (all teams, then submit)

```
attack.py --version v1 --service <service_id> --url http://10.10.10.10/ --token <OUR_TOKEN>
```

The runner reads `/flag_ids?service=<id>` (needs the team token), runs the exploit
against every team's host, de-dups, and submits via `PUT /flags`. `--no-submit`
steals without submitting. `CS_URL` / `CS_TOKEN` env vars replace `--url` / `--token`.
