# checker v2

Self-contained checker for service version **v2** (Gornilo-based, HTTP-only).

```sh
pip install -r requirements.txt
python3 checker.py check 127.0.0.1:8080
python3 checker.py put   127.0.0.1:8080 <flag_id> FLAG{...} <vuln_id>
python3 checker.py get   127.0.0.1:8080 <flag_id> FLAG{...} <vuln_id>
python3 checker.py info
```

- `flags.py` -- put/get logic for the three flags (v1..v4 identical).
- `checker.py` -- baseline + the v2 functional probe (`extra_check`), and the
  three flag handlers.

Vuln ids: `1` = playlist description, `2` = playlist comment, `3` = profile.
