from pydantic import BaseModel, Field


class Credentials(BaseModel):
    username: str = Field(min_length=3, max_length=64)
    password: str = Field(min_length=6, max_length=128)


class TokenOut(BaseModel):
    token: str
    is_admin: bool = False


class ContextOut(BaseModel):
    username: str
    context: str
    is_admin: bool = False


class ContextIn(BaseModel):
    context: str = Field(min_length=1, max_length=4096)


class OkOut(BaseModel):
    ok: bool


class ObservationIn(BaseModel):
    city: str = Field(min_length=2, max_length=64)
    temperature: float = Field(ge=-90, le=60)
    wind_speed: float = Field(ge=0, le=200)
    pressure: float = Field(ge=600, le=1100)
    humidity: float = Field(ge=0, le=100)
    precipitation: float = Field(ge=0, le=2000)


class ObservationOut(ObservationIn):
    id: int
    created: float


class TicketIn(BaseModel):
    text: str = Field(min_length=3, max_length=4096)


class TicketOut(BaseModel):
    id: int
    text: str
    created: float


class AdminTicketOut(BaseModel):
    id: int
    username: str
    text: str
    created: float


class AdminObservationOut(BaseModel):
    id: int
    username: str
    city: str
    temperature: float
    wind_speed: float
    pressure: float
    humidity: float
    precipitation: float
    created: float


class FeedEntryOut(BaseModel):
    id: int
    username: str
    city: str
    temperature: float
    wind_speed: float
    pressure: float
    humidity: float
    precipitation: float
    created: float
