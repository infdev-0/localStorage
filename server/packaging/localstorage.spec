# PyInstaller spec - a folder build `localstorage/` (localstorage.exe inside on Windows).
# Folder builds start instantly (no unpacking to a temp folder on every launch) and compress far
# better than a one-file exe. Build from server/:   pyinstaller packaging/localstorage.spec --noconfirm
import sys
from pathlib import Path

backend = str(Path(SPECPATH).parent / "backend")

a = Analysis(
    [backend + "/localstorage_cli.py"],
    pathex=[backend],
    hiddenimports=[
        "main", "auth", "config", "storage", "uploads", "thumbs", "documents", "quota", "models", "pairing", "setup_wizard", "segno",
        "uvicorn.logging", "uvicorn.loops.auto", "uvicorn.loops.asyncio",
        "uvicorn.protocols.http.auto", "uvicorn.protocols.http.h11_impl",
        "uvicorn.lifespan.on", "multipart", "anyio._backends._asyncio",
    ],
    # Things the server never uses: keeps the download small.
    excludes=["tkinter", "unittest", "pydoc", "test", "setuptools", "pip", "distutils",
              "cryptography", "mypy", "psutil", "watchfiles", "websockets", "wsproto", "yaml", "numpy", "IPython", "pytest"],
    noarchive=False,
)
pyz = PYZ(a.pure)
exe = EXE(pyz, a.scripts, [], exclude_binaries=True, name="localstorage", console=True, upx=False)
coll = COLLECT(exe, a.binaries, a.datas, strip=(sys.platform != "win32"), upx=False, name="localstorage")
