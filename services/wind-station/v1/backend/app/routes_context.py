from fastapi import APIRouter, Depends
from sqlalchemy.ext.asyncio import AsyncSession

from .db import get_session
from .deps import current_user
from .models import User
from .schemas import ContextIn, ContextOut, OkOut

router = APIRouter(prefix="/api", tags=["context"])


@router.get("/context", response_model=ContextOut)
async def get_context(user: User = Depends(current_user)) -> ContextOut:
    return ContextOut(
        username=user.username,
        context=user.context,
        is_admin=bool(user.is_admin),
    )


@router.post("/context", response_model=OkOut)
async def set_context(
    data: ContextIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> OkOut:
    user.context = data.context
    await session.commit()
    return OkOut(ok=True)
