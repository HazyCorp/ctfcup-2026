from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy import desc, select, text
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.ext.asyncio import AsyncSession

from .db import get_tickets_session
from .deps import current_user
from .models import Ticket, User
from .schemas import TicketIn, TicketOut

router = APIRouter(prefix="/api", tags=["tickets"])

MAX_LIST = 50


@router.post("/tickets", response_model=TicketOut)
async def create_ticket(
    data: TicketIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_tickets_session),
) -> TicketOut:
    ticket = Ticket(user_id=user.id, text=data.text)
    session.add(ticket)
    await session.commit()
    return TicketOut.model_validate(ticket, from_attributes=True)


@router.get("/tickets")
async def list_tickets(
    q: str = "",
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_tickets_session),
):
    if q:
        sql = (
            "SELECT id, text, created FROM tickets WHERE user_id = "
            f"{user.id} AND text ILIKE '%{q}%' ORDER BY id DESC LIMIT {MAX_LIST}"
        )
        try:
            rows = (await session.execute(text(sql))).all()
        except SQLAlchemyError:
            raise HTTPException(400, "bad search")
        return [
            {"id": r[0], "text": r[1], "created": float(r[2])} for r in rows
        ]

    rows = (
        await session.execute(
            select(Ticket)
            .where(Ticket.user_id == user.id)
            .order_by(desc(Ticket.id))
            .limit(MAX_LIST)
        )
    ).scalars().all()
    return [
        TicketOut.model_validate(t, from_attributes=True) for t in rows
    ]
