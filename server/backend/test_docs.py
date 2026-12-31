import os, subprocess, time, sys, httpx
B="http://127.0.0.1:8124"
def run(extra, checks):
    env=dict(os.environ, STORAGE_ROOT="/tmp/sroot_d", **extra)
    p=subprocess.Popen([sys.executable,"-m","uvicorn","main:app","--port","8124"],env=env,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    try:
        for _ in range(50):
            try: httpx.get(B+"/health"); break
            except Exception: time.sleep(.2)
        h=httpx.get(B+"/health").json()
        if not h["paired"]:
            key=httpx.post(B+"/pair",json={"login_code":"123456"}).json()["api_key"]; open("/tmp/k","w").write(key)
        key=open("/tmp/k").read()
        tok=httpx.post(B+"/login",json={"api_key":key,"login_code":"123456"}).json()["access_token"]
        checks(httpx.Client(base_url=B,headers={"Authorization":"Bearer "+tok},timeout=30))
    finally: p.terminate(); p.wait()
def c1(c):
    assert httpx.get(B+"/documents").status_code==401
    i=c.get("/documents/info").json(); assert i["folder"]=="Documents" and i["allow_delete"]
    r=c.post("/documents/upload",params={"path":"Notes/a.pdf"},files={"file":("a.pdf",b"%PDF"*1000)}); assert r.status_code==200 and r.json()["size"]==4000,r.text
    assert c.post("/documents/upload",params={"path":"pic.JPG"},files={"file":("x",b"1")}).status_code==415
    assert c.post("/documents/upload",params={"path":"v.mp4"},files={"file":("x",b"1")}).status_code==415
    assert c.post("/documents/upload",params={"path":"../evil.txt"},files={"file":("x",b"1")}).status_code==400
    assert c.post("/documents/upload",params={"path":"x.part"},files={"file":("x",b"1")}).status_code==400
    assert c.post("/documents/upload",params={"path":""},files={"file":("x",b"1")}).status_code==400
    assert c.post("/documents/mkdir",json={"path":"Empty"}).status_code==200
    assert c.post("/documents/mkdir",json={"path":"Empty"}).status_code==409
    l=c.get("/documents").json()["items"]; names={i["path"] for i in l}
    assert names=={"Notes","Notes/a.pdf","Empty"},names
    assert c.get("/documents",params={"path":"../"}).status_code==400
    assert c.get("/documents",params={"path":"nope"}).status_code==404
    assert c.request("DELETE","/documents",json={"path":"Notes"}).status_code==409
    assert c.request("DELETE","/documents",json={"path":"../../etc"}).status_code in (400,404)
    assert c.request("DELETE","/documents",json={"path":""}).status_code==400
    assert c.request("DELETE","/documents",json={"path":"Notes/a.pdf"}).status_code==200
    assert not os.path.exists("/tmp/sroot_d/Documents/Notes/a.pdf")
    assert c.request("DELETE","/documents",json={"path":"Empty"}).status_code==200
    assert c.request("DELETE","/documents",json={"path":"Empty"}).status_code==404
    os.makedirs("/tmp/sroot_d/Photos and Videos",exist_ok=True); open("/tmp/sroot_d/Photos and Videos/p.jpg","w").write("x")
    assert c.request("DELETE","/documents",json={"path":"../Photos and Videos/p.jpg"}).status_code==400
    assert os.path.exists("/tmp/sroot_d/Photos and Videos/p.jpg")
def c2(c):
    c.post("/documents/upload",params={"path":"b.txt"},files={"file":("b",b"hi")})
    assert c.request("DELETE","/documents",json={"path":"b.txt"}).status_code==403
    assert c.post("/documents/upload",params={"path":"big.bin"},files={"file":("b",b"x"*(2*1024*1024))}).status_code==413
    assert not os.path.exists("/tmp/sroot_d/Documents/big.bin") and not os.path.exists("/tmp/sroot_d/Documents/big.bin.part")
import shutil; shutil.rmtree("/tmp/sroot_d",ignore_errors=True)
run({},c1); print("default ok")
run({"DOCUMENTS_ALLOW_DELETE":"false","DOCUMENTS_MAX_UPLOAD_MB":"1"},c2); print("controls ok")
print("ALL DOCUMENTS TESTS PASSED")
