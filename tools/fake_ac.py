#!/usr/bin/env python3
"""Fake Gree AC on localhost for testing. Independent crypto (python 'cryptography').
usage: fake_ac.py <port> <ecb|gcm> <mac>
ECB mode pads replies with ZEROS (not PKCS7) to check the client's lenient decrypt.
GCM mode ignores ECB binds entirely, so the client must fall back."""
import base64, json, os, socket, sys, tempfile
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

PORT, MODE, MAC = int(sys.argv[1]), sys.argv[2], sys.argv[3]
GEN = b"a3K8Bx%2r8Y7#xDh"
GEN_GCM = b"{yxAHAY_Lm6pbC/<"
NONCE = bytes([0x54,0x40,0x78,0x44,0x49,0x67,0x5a,0x51,0x6c,0x5e,0x63,0x13])
AAD = b"qualcomm-test"
DEVKEY = b"Ab12Cd34Ef56Gh78"
state = {"Pow": 0, "Mod": 4, "SetTem": 25, "WdSpd": 0, "TemSen": 63, "Lig": 1, "TemUn": 0,
         "SwUpDn": 0, "Tur": 0, "Quiet": 0, "SwhSlp": 0, "SlpMod": 0, "Health": 0, "Blo": 0}
if MODE == "gcm":
    state.update({"SwingLfRig": 0, "Air": 0, "TemSen": 0})  # GCM fake: full set, but no room sensor (reports 0)
log = open(os.path.join(tempfile.gettempdir(), f"fake_ac_{PORT}.log"), "w", buffering=1)

def ecb_enc(obj, key):
    raw = json.dumps(obj).encode()
    raw += b"\x00" * (16 - len(raw) % 16)  # zero padding on purpose
    e = Cipher(algorithms.AES(key), modes.ECB()).encryptor()
    return base64.b64encode(e.update(raw) + e.finalize()).decode()

def ecb_dec(b64, key):
    d = Cipher(algorithms.AES(key), modes.ECB()).decryptor()
    raw = d.update(base64.b64decode(b64)) + d.finalize()
    s = raw.decode("utf-8", "ignore")
    return json.loads(s[: s.rindex("}") + 1])

def gcm_enc(obj, key):
    e = Cipher(algorithms.AES(key), modes.GCM(NONCE)).encryptor()
    e.authenticate_additional_data(AAD)
    ct = e.update(json.dumps(obj).encode()) + e.finalize()
    return base64.b64encode(ct).decode(), base64.b64encode(e.tag).decode()

def gcm_dec(b64, tag, key):
    d = Cipher(algorithms.AES(key), modes.GCM(NONCE, base64.b64decode(tag))).decryptor()
    d.authenticate_additional_data(AAD)
    return json.loads(d.update(base64.b64decode(b64)) + d.finalize())

def reply(sock, addr, inner, key):
    out = {"t": "pack", "i": 0, "uid": 0, "cid": MAC, "tcid": ""}
    if MODE == "gcm":
        out["pack"], out["tag"] = gcm_enc(inner, key)
    else:
        out["pack"] = ecb_enc(inner, key)
    sock.sendto(json.dumps(out).encode(), addr)

s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
s.bind(("127.0.0.1", PORT))
print("ready", flush=True)
while True:
    data, addr = s.recvfrom(8192)
    msg = json.loads(data)
    log.write(f"IN {data.decode()}\n")
    t = msg.get("t")
    if t == "scan":
        reply(s, addr, {"t": "dev", "cid": MAC, "mac": MAC, "name": "", "ver": "V1.2.1", "mid": "10001", "bc": "gree"},
              GEN_GCM if MODE == "gcm" else GEN)
    elif t == "wlan":
        state["wlan"] = msg
        s.sendto(b'{"t":"ret","r":200}', addr)
    elif t == "pack":
        is_gcm_msg = "tag" in msg
        if MODE == "gcm" and not is_gcm_msg:
            continue  # newer modules don't answer ECB
        try:
            if msg.get("i") == 1:
                inner = gcm_dec(msg["pack"], msg["tag"], GEN_GCM) if is_gcm_msg else ecb_dec(msg["pack"], GEN)
            else:
                inner = gcm_dec(msg["pack"], msg["tag"], DEVKEY) if is_gcm_msg else ecb_dec(msg["pack"], DEVKEY)
        except Exception as e:
            log.write(f"decrypt fail {e}\n"); continue
        log.write(f"INNER {json.dumps(inner)}\n")
        it = inner.get("t")
        if it == "bind":
            reply(s, addr, {"t": "bindok", "mac": MAC, "key": DEVKEY.decode(), "r": 200},
                  GEN_GCM if MODE == "gcm" else GEN)
        elif it == "status":
            cols = [c for c in inner["cols"] if c in state]  # unsupported fields are left out
            reply(s, addr, {"t": "dat", "mac": MAC, "r": 200, "cols": cols, "dat": [state[c] for c in cols]}, DEVKEY)
        elif it == "cmd":
            if any(k not in state for k in inner["opt"]):  # unknown field: refuse the command
                reply(s, addr, {"t": "res", "mac": MAC, "r": 400}, DEVKEY); continue
            for k, v in zip(inner["opt"], inner["p"]):
                state[k] = v
                if k == "Tur" and v: state["Quiet"] = 0   # Turbo and Quiet cancel each other
                if k == "Quiet" and v: state["Tur"] = 0
            reply(s, addr, {"t": "res", "mac": MAC, "r": 200, "opt": inner["opt"], "p": inner["p"], "val": inner["p"]}, DEVKEY)
