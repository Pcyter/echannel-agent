"""RDMP 领域 SQLAlchemy 2.0 映射（7 张表，只读复用 scripts/mysql/01..04）。"""

from __future__ import annotations

from sqlalchemy import BigInteger, Column, Date, DateTime, Integer, SmallInteger, String, Text, text
from sqlalchemy.orm import DeclarativeBase


class Base(DeclarativeBase):
    pass


class ReqProject(Base):
    __tablename__ = "t_req_project"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    project_code = Column(String(32), nullable=False)
    name = Column(String(128), nullable=False)
    description = Column(String(512), nullable=True)
    owner = Column(String(64), nullable=True)
    status = Column(SmallInteger, nullable=False, server_default=text("1"))
    deleted = Column(SmallInteger, nullable=False, server_default=text("0"))
    created_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))
    updated_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))


class ReqRequirement(Base):
    __tablename__ = "t_req_requirement"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    req_code = Column(String(32), nullable=False)
    project_id = Column(BigInteger, nullable=True)
    title = Column(String(200), nullable=False)
    description = Column(Text, nullable=True)
    type = Column(String(32), nullable=False, server_default=text("'FEATURE'"))
    priority = Column(String(16), nullable=False, server_default=text("'P2'"))
    status = Column(String(16), nullable=False, server_default=text("'DRAFT'"))
    owner = Column(String(64), nullable=True)
    reporter = Column(String(64), nullable=True)
    reviewer = Column(String(64), nullable=True)
    expect_date = Column(Date, nullable=True)
    accept_date = Column(Date, nullable=True)
    version = Column(Integer, nullable=False, server_default=text("1"))
    created_by = Column(String(64), nullable=True)
    updated_by = Column(String(64), nullable=True)
    deleted = Column(SmallInteger, nullable=False, server_default=text("0"))
    created_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))
    updated_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))


class ReqComment(Base):
    __tablename__ = "t_req_comment"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    requirement_id = Column(BigInteger, nullable=False)
    content = Column(String(2000), nullable=False)
    author = Column(String(64), nullable=True)
    deleted = Column(SmallInteger, nullable=False, server_default=text("0"))
    created_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))


class ReqHistory(Base):
    __tablename__ = "t_req_history"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    requirement_id = Column(BigInteger, nullable=False)
    action = Column(String(16), nullable=False)
    field = Column(String(32), nullable=True)
    old_value = Column(String(512), nullable=True)
    new_value = Column(String(512), nullable=True)
    remark = Column(String(512), nullable=True)
    operator = Column(String(64), nullable=True)
    created_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))


class ReqCodeSeq(Base):
    __tablename__ = "t_req_code_seq"

    stat_date = Column(Date, primary_key=True)
    seq = Column(Integer, nullable=False, server_default=text("0"))


class SysDictType(Base):
    __tablename__ = "t_sys_dict_type"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    dict_type = Column(String(64), nullable=False)
    name = Column(String(128), nullable=False)
    remark = Column(String(512), nullable=True)
    status = Column(SmallInteger, nullable=False, server_default=text("1"))
    created_by = Column(String(64), nullable=True)
    updated_by = Column(String(64), nullable=True)
    created_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))
    updated_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))


class SysDictItem(Base):
    __tablename__ = "t_sys_dict_item"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    dict_type = Column(String(64), nullable=False)
    item_code = Column(String(32), nullable=False)
    item_label = Column(String(128), nullable=False)
    sort = Column(Integer, nullable=False, server_default=text("0"))
    color = Column(String(32), nullable=True)
    status = Column(SmallInteger, nullable=False, server_default=text("1"))
    version = Column(Integer, nullable=False, server_default=text("1"))
    remark = Column(String(512), nullable=True)
    created_by = Column(String(64), nullable=True)
    updated_by = Column(String(64), nullable=True)
    created_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))
    updated_at = Column(DateTime, nullable=False, server_default=text("CURRENT_TIMESTAMP(3)"))
