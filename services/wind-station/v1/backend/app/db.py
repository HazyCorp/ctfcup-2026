from collections.abc import AsyncIterator

from sqlalchemy.ext.asyncio import (
    AsyncSession,
    async_sessionmaker,
    create_async_engine,
)
from sqlalchemy.orm import DeclarativeBase

from .settings import WS_DSN, WS_TICKETS_DSN

engine = create_async_engine(WS_DSN, pool_pre_ping=True, pool_size=15, max_overflow=15)
tickets_engine = create_async_engine(
    WS_TICKETS_DSN, pool_pre_ping=True, pool_size=15, max_overflow=15
)

SessionFactory = async_sessionmaker(engine, expire_on_commit=False)
TicketsSessionFactory = async_sessionmaker(tickets_engine, expire_on_commit=False)


class Base(DeclarativeBase):
    pass


async def get_session() -> AsyncIterator[AsyncSession]:
    async with SessionFactory() as session:
        yield session


async def get_tickets_session() -> AsyncIterator[AsyncSession]:
    async with TicketsSessionFactory() as session:
        yield session
