import asyncio
from concurrent.futures import ThreadPoolExecutor
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from sqlalchemy import select, text
from sqlalchemy.ext.asyncio import create_async_engine

from . import models
from .cleaner import cleaner_loop
from .db import Base, SessionFactory, engine, tickets_engine
from .routes_admin import router as admin_router
from .routes_auth import router as auth_router
from .routes_context import router as context_router
from .routes_feed import router as feed_router
from .routes_health import router as health_router
from .routes_observations import router as observations_router
from .routes_tickets import router as tickets_router
from .security import hash_password, new_context, new_salt
from .settings import ADMIN_PASSWORD, ADMIN_USER, WS_SETUP_DSN


MIGRATIONS = [
    "ALTER TABLE observations ADD COLUMN IF NOT EXISTS city text NOT NULL DEFAULT ''",
    "ALTER TABLE users ADD COLUMN IF NOT EXISTS is_admin boolean NOT NULL DEFAULT false",
]

ROLE_SETUP = [
    "DO $$ BEGIN CREATE ROLE wind_app LOGIN PASSWORD 'wind_app'; "
    "EXCEPTION WHEN duplicate_object THEN NULL; END $$",
    "DO $$ BEGIN CREATE ROLE wind_tickets LOGIN PASSWORD 'wind_tickets'; "
    "EXCEPTION WHEN duplicate_object THEN NULL; END $$",
    "GRANT SELECT, INSERT, UPDATE, DELETE ON users, sessions, observations "
    "TO wind_app",
    "GRANT USAGE, SELECT ON SEQUENCE users_id_seq, observations_id_seq TO wind_app",
    "GRANT SELECT, INSERT ON tickets TO wind_tickets",
    "GRANT USAGE, SELECT ON SEQUENCE tickets_id_seq TO wind_tickets",
]


async def seed_admin() -> None:
    if not ADMIN_USER or not ADMIN_PASSWORD:
        return
    async with SessionFactory() as session:
        user = (
            await session.execute(
                select(models.User).where(models.User.username == ADMIN_USER)
            )
        ).scalar_one_or_none()
        if user is not None:
            if not user.is_admin:
                user.is_admin = True
                await session.commit()
            return
        salt = new_salt()
        pass_hash = await asyncio.to_thread(hash_password, ADMIN_PASSWORD, salt)
        session.add(
            models.User(
                username=ADMIN_USER,
                pass_hash=pass_hash,
                salt=salt,
                context=new_context(),
                is_admin=True,
            )
        )
        await session.commit()


@asynccontextmanager
async def lifespan(_: FastAPI):
    loop = asyncio.get_running_loop()
    loop.set_default_executor(ThreadPoolExecutor(max_workers=8))
    setup_engine = create_async_engine(WS_SETUP_DSN)
    try:
        async with setup_engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
            for stmt in MIGRATIONS + ROLE_SETUP:
                await conn.execute(text(stmt))
    finally:
        await setup_engine.dispose()
    await seed_admin()
    task = asyncio.create_task(cleaner_loop())
    try:
        yield
    finally:
        task.cancel()
        await asyncio.gather(task, return_exceptions=True)
        await engine.dispose()
        await tickets_engine.dispose()


app = FastAPI(
    lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None
)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)
app.include_router(health_router)
app.include_router(auth_router)
app.include_router(context_router)
app.include_router(observations_router)
app.include_router(tickets_router)
app.include_router(feed_router)
app.include_router(admin_router)
