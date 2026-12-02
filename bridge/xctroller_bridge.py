#!/usr/bin/env python3
"""XCtroller bridge: receives the phone's pad over Wi-Fi and plays it as a virtual Xbox controller
on this Windows PC, so the Xbox app (Remote Play) can pass it on to your Xbox One / Series X.

Setup (Windows):
  1. Install ViGEmBus:  https://github.com/nefarius/ViGEmBus/releases
  2. pip install vgamepad
  3. python xctroller_bridge.py
  4. In XCtroller choose "Wi-Fi to PC" and type the address this prints.
Allow Python through the Windows firewall when asked (UDP port 38517, private network).
"""
import socket
import struct
import sys
import time

PORT = 38517
MAGIC = b"XCT1"
LEN = 20


def decode(data):
    """Returns (seq, buttons, lt, rt, lx, ly, rx, ry) or None. Mirrors src/packet.rs."""
    if len(data) != LEN or data[:4] != MAGIC:
        return None
    return struct.unpack("<IHBBhhhh", data[4:])


def local_addresses():
    found = set()
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            found.add(info[4][0])
    except OSError:
        pass
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1))  # no traffic is sent; picks the LAN interface
        found.add(s.getsockname()[0])
        s.close()
    except OSError:
        pass
    return sorted(a for a in found if not a.startswith("127."))


def self_test():
    # Same bytes as known_bytes_for_the_pc_side in src/packet.rs (A + d-pad right, LX full right, RT full).
    sample = bytes.fromhex("5843543101000000081000ffff7f000000000000")
    got = decode(sample)
    assert got == (1, 0x1008, 0, 255, 32767, 0, 0, 0), got
    assert decode(b"junk") is None
    print("self-test ok")


def main():
    if "--self-test" in sys.argv:
        self_test()
        return
    try:
        import vgamepad as vg
    except ImportError:
        sys.exit("vgamepad is missing. Run: pip install vgamepad   (and install ViGEmBus first)")

    pad = vg.VX360Gamepad()
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.bind(("0.0.0.0", PORT))
    sock.settimeout(1.0)
    print("XCtroller bridge is running. Type one of these addresses in the app:")
    for a in local_addresses():
        print("   ", a)

    last_seq = -1
    last_seen = time.time()
    phone = None
    while True:
        try:
            data, addr = sock.recvfrom(64)
        except socket.timeout:
            # Phone went quiet: let go of everything so nothing stays pressed.
            if phone and time.time() - last_seen > 2:
                pad.reset()
                pad.update()
                print("phone", phone, "stopped sending; buttons released")
                phone = None
                last_seq = -1
            continue
        pkt = decode(data)
        if pkt is None:
            continue
        seq, buttons, lt, rt, lx, ly, rx, ry = pkt
        if phone != addr[0]:
            phone = addr[0]
            print("connected:", phone)
        last_seen = time.time()
        sock.sendto(MAGIC + b"OK", addr)  # lets the phone show "Connected"
        if seq < last_seq and last_seq - seq < 1000:
            continue  # old UDP packet that arrived late
        last_seq = seq
        r = pad.report
        r.wButtons = buttons
        r.bLeftTrigger = lt
        r.bRightTrigger = rt
        r.sThumbLX, r.sThumbLY, r.sThumbRX, r.sThumbRY = lx, ly, rx, ry
        pad.update()


if __name__ == "__main__":
    main()
