import os

WS_DSN = os.environ.get(
    "WS_DSN",
    "postgresql+asyncpg://wind_app:wind_app@localhost:5432/windstation",
)

WS_TICKETS_DSN = os.environ.get(
    "WS_TICKETS_DSN",
    "postgresql+asyncpg://wind_tickets:wind_tickets@localhost:5432/windstation",
)

WS_SETUP_DSN = os.environ.get(
    "WS_SETUP_DSN",
    "postgresql+asyncpg://wind:wind@localhost:5432/windstation",
)

TTL_SECONDS = int(os.environ.get("WS_TTL", str(60 * 40)))

CLEAN_INTERVAL = 60

ADMIN_USER = os.environ.get("WS_ADMIN_USER", "")


def _secret(name: str) -> str:
    value = os.environ.get(name, "")
    if value:
        return value
    path = os.environ.get(name + "_FILE", "")
    if path:
        try:
            with open(path, encoding="utf-8") as fh:
                return fh.read().strip()
        except OSError:
            return ""
    return ""


ADMIN_PASSWORD = _secret("WS_ADMIN_PASSWORD")
