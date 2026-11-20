import asyncio
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from sqlalchemy import text

from . import models
from .cleaner import cleaner_loop
from .db import Base, engine
from .routes_auth import router as auth_router
from .routes_context import router as context_router
from .routes_feed import router as feed_router
from .routes_health import router as health_router
from .routes_observations import router as observations_router


MIGRATIONS = [
    "ALTER TABLE observations ADD COLUMN IF NOT EXISTS city text NOT NULL DEFAULT ''",
]


@asynccontextmanager
async def lifespan(_: FastAPI):
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
        for stmt in MIGRATIONS:
            await conn.execute(text(stmt))
    task = asyncio.create_task(cleaner_loop())
    try:
        yield
    finally:
        task.cancel()
        await asyncio.gather(task, return_exceptions=True)
        await engine.dispose()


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
app.include_router(feed_router)
