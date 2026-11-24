import asyncio
import logging
import time

from sqlalchemy import delete, select

from .db import SessionFactory
from .models import AuthSession, User
from .settings import CLEAN_INTERVAL, TTL_SECONDS

log = logging.getLogger("wind-station.cleaner")


async def _sweep_once() -> None:
    bound = time.time() - TTL_SECONDS
    async with SessionFactory() as session:
        stale_ids = (
            await session.execute(
                select(User.id).where(
                    User.created < bound, User.is_admin.is_(False)
                )
            )
        ).scalars().all()
        if stale_ids:
            await session.execute(
                delete(AuthSession).where(AuthSession.user_id.in_(stale_ids))
            )
            await session.execute(delete(User).where(User.id.in_(stale_ids)))
        await session.execute(delete(AuthSession).where(AuthSession.created < bound))
        await session.commit()


async def cleaner_loop() -> None:
    while True:
        await asyncio.sleep(CLEAN_INTERVAL)
        try:
            await _sweep_once()
        except Exception:
            log.exception("sweep failed")
