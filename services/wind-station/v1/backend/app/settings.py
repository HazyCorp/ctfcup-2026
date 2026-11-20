import os

WS_DSN = os.environ.get(
    "WS_DSN",
    "postgresql+asyncpg://wind:wind@localhost:5432/windstation",
)

TTL_SECONDS = int(os.environ.get("WS_TTL", str(60 * 40)))

CLEAN_INTERVAL = 60
