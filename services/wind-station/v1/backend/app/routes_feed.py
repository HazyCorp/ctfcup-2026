from fastapi import APIRouter, Depends
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from .db import get_session
from .models import Observation, User
from .schemas import FeedEntryOut

router = APIRouter(prefix="/api", tags=["feed"])

MAX_FEED = 50


@router.get("/feed", response_model=list[FeedEntryOut])
async def feed(
    session: AsyncSession = Depends(get_session),
) -> list[FeedEntryOut]:
    rows = (
        await session.execute(
            select(Observation, User.username)
            .join(User, User.id == Observation.user_id)
            .order_by(Observation.id.desc())
            .limit(MAX_FEED)
        )
    ).all()
    return [
        FeedEntryOut(
            id=obs.id,
            username=username,
            city=obs.city,
            temperature=obs.temperature,
            wind_speed=obs.wind_speed,
            pressure=obs.pressure,
            humidity=obs.humidity,
            precipitation=obs.precipitation,
            created=obs.created,
        )
        for obs, username in rows
    ]
