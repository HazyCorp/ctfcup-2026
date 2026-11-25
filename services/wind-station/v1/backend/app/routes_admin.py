from fastapi import APIRouter, Depends
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from .db import get_session, get_tickets_session
from .deps import current_admin
from .models import Observation, Ticket, User
from .schemas import AdminObservationOut, AdminTicketOut

router = APIRouter(prefix="/api/admin", tags=["admin"])

MAX_LIST = 200


@router.get("/observations", response_model=list[AdminObservationOut])
async def admin_observations(
    _: User = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
) -> list[AdminObservationOut]:
    rows = (
        await session.execute(
            select(Observation, User.username)
            .join(User, User.id == Observation.user_id)
            .order_by(Observation.id.desc())
            .limit(MAX_LIST)
        )
    ).all()
    return [
        AdminObservationOut(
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


@router.get("/tickets", response_model=list[AdminTicketOut])
async def admin_tickets(
    _: User = Depends(current_admin),
    session: AsyncSession = Depends(get_session),
    tickets_session: AsyncSession = Depends(get_tickets_session),
) -> list[AdminTicketOut]:
    tickets = (
        await tickets_session.execute(
            select(Ticket).order_by(Ticket.id.desc()).limit(MAX_LIST)
        )
    ).scalars().all()

    ids = {t.user_id for t in tickets}
    names: dict[int, str] = {}
    if ids:
        users = (
            await session.execute(select(User.id, User.username).where(User.id.in_(ids)))
        ).all()
        names = {u.id: u.username for u in users}

    return [
        AdminTicketOut(
            id=t.id,
            username=names.get(t.user_id, "?"),
            text=t.text,
            created=t.created,
        )
        for t in tickets
    ]
