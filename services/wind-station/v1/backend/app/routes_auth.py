import asyncio
import secrets

from fastapi import APIRouter, HTTPException
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError

from .db import SessionFactory
from .models import AuthSession, User
from .schemas import Credentials, TokenOut
from .security import hash_password, new_context, new_salt, session_token

router = APIRouter(prefix="/api", tags=["auth"])


@router.post("/register", response_model=TokenOut)
async def register(cred: Credentials) -> TokenOut:
    salt = new_salt()
    pass_hash = await asyncio.to_thread(hash_password, cred.password, salt)
    token = session_token(cred.username)
    async with SessionFactory() as session:
        user = User(
            username=cred.username,
            pass_hash=pass_hash,
            salt=salt,
            context=new_context(),
        )
        session.add(user)
        try:
            await session.flush()
        except IntegrityError:
            await session.rollback()
            raise HTTPException(409, "username taken")
        await session.merge(AuthSession(token=token, user_id=user.id))
        await session.commit()
    return TokenOut(token=token, is_admin=False)


@router.post("/login", response_model=TokenOut)
async def login(cred: Credentials) -> TokenOut:
    async with SessionFactory() as session:
        user = (
            await session.execute(
                select(User).where(User.username == cred.username)
            )
        ).scalar_one_or_none()
    salt = user.salt if user else new_salt()
    want = await asyncio.to_thread(hash_password, cred.password, salt)
    if user is None or not secrets.compare_digest(user.pass_hash, want):
        raise HTTPException(401, "invalid credentials")
    token = session_token(user.username)
    async with SessionFactory() as session:
        await session.merge(AuthSession(token=token, user_id=user.id))
        await session.commit()
    return TokenOut(token=token, is_admin=bool(user.is_admin))
