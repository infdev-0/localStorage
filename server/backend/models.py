from pydantic import BaseModel


class PairRequest(BaseModel):
    login_code: str  # the PIN/code you choose during setup, e.g. a 6+ digit code


class LoginRequest(BaseModel):
    api_key: str
    login_code: str


class DeleteRequest(BaseModel):
    path: str


class MkdirRequest(BaseModel):
    path: str  # relative path of the new folder, e.g. "Documents/Reports"


class MoveRequest(BaseModel):
    source: str
    destination: str


class CopyRequest(BaseModel):
    source: str
    destination: str


class RenameRequest(BaseModel):
    path: str
    new_name: str  # just the new filename, not a full path

