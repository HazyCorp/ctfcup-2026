from fastapi import APIRouter, Depends
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from .db import get_session
from .deps import current_user
from .models import Observation, User
from .schemas import ObservationIn, ObservationOut

router = APIRouter(prefix="/api", tags=["observations"])

MAX_LIST = 50


@router.post("/observations", response_model=ObservationOut)
async def create_observation(
    data: ObservationIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ObservationOut:
    obs = Observation(user_id=user.id, **data.model_dump())
    session.add(obs)
    await session.commit()
    return ObservationOut.model_validate(obs, from_attributes=True)


@router.get("/observations", response_model=list[ObservationOut])
async def list_observations(
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> list[ObservationOut]:
    rows = (
        await session.execute(
            select(Observation)
            .where(Observation.user_id == user.id)
            .order_by(Observation.id.desc())
            .limit(MAX_LIST)
        )
    ).scalars().all()
    return [
        ObservationOut.model_validate(r, from_attributes=True) for r in rows
    ]
