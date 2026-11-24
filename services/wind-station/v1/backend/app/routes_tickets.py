from fastapi import APIRouter, Depends
from sqlalchemy.ext.asyncio import AsyncSession

from .db import get_session
from .deps import current_user
from .models import Ticket, User
from .schemas import TicketIn, TicketOut

router = APIRouter(prefix="/api", tags=["tickets"])


@router.post("/tickets", response_model=TicketOut)
async def create_ticket(
    data: TicketIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> TicketOut:
    ticket = Ticket(user_id=user.id, text=data.text)
    session.add(ticket)
    await session.commit()
    return TicketOut.model_validate(ticket, from_attributes=True)
