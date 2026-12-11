"""Strict transport models for analysis-contract v1. No persistence or user auth."""
from datetime import datetime, timezone
from typing import Annotated, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, StrictBool, StrictInt, StringConstraints, field_validator, model_validator

Counter = Annotated[StrictInt, Field(ge=0, le=9007199254740991)]
Identifier = Annotated[str, StringConstraints(strict=True, min_length=1)]


class ContractModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


def utc_date(value: object) -> datetime:
    # Do not accept epoch numbers or naive dates even though Pydantic can coerce them.
    if not isinstance(value, str):
        raise ValueError("ISO datetime required")
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        raise ValueError("Invalid ISO datetime") from None
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise ValueError("Timezone required")
    try:
        return parsed.astimezone(timezone.utc)
    except (ValueError, OverflowError):
        raise ValueError("Datetime out of UTC range") from None


class Source(ContractModel):
    name: Annotated[str, StringConstraints(strict=True, min_length=1)]
    platform: Literal["archive", "bluesky", "mastodon"]
    datasetKind: Literal["personal", "synthetic"]
    partial: StrictBool


class Period(ContractModel):
    from_: datetime | None = Field(alias="from")
    to: datetime | None

    @field_validator("from_", "to", mode="before")
    @classmethod
    def dates(cls, value):
        return None if value is None else utc_date(value)

    @model_validator(mode="after")
    def ordered(self):
        if self.from_ is not None and self.to is not None and self.from_ >= self.to:
            raise ValueError("Period must be increasing")
        return self


class Parameters(ContractModel):
    maxClusters: Annotated[StrictInt, Field(ge=2, le=8)]
    seed: Annotated[StrictInt, Field(ge=0, le=4294967295)]


class Post(ContractModel):
    id: Identifier
    publishedAt: datetime
    text: Annotated[str, StringConstraints(strict=True, max_length=50000)]
    hashtags: Annotated[list[Annotated[str, StringConstraints(strict=True)]], Field(max_length=100)] | None
    likes: Counter | None
    replies: Counter | None
    reposts: Counter | None

    @field_validator("id")
    @classmethod
    def nonblank_id(cls, value):
        if not value.strip():
            raise ValueError("Blank post id")
        return value

    @field_validator("publishedAt", mode="before")
    @classmethod
    def date(cls, value):
        return utc_date(value)


class AnalysisRequest(ContractModel):
    schemaVersion: StrictInt
    jobId: UUID
    source: Source
    period: Period
    parameters: Parameters
    posts: Annotated[list[Post], Field(min_length=1, max_length=1000)]

    @field_validator("schemaVersion")
    @classmethod
    def version(cls, value):
        if value != 1:
            raise ValueError("Unsupported schema version")
        return value

    @model_validator(mode="after")
    def consistent(self):
        if len({post.id for post in self.posts}) != len(self.posts):
            raise ValueError("Duplicate post ids")
        if sum(len(post.text) for post in self.posts) > 2000000:
            raise ValueError("Too many text characters")
        for post in self.posts:
            if self.period.from_ is not None and post.publishedAt < self.period.from_:
                raise ValueError("Post before period")
            if self.period.to is not None and post.publishedAt >= self.period.to:
                raise ValueError("Post outside exclusive upper period bound")
        return self
