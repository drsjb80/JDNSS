#!/usr/bin/env python3
"""Pretend to be another host that already owns an mDNS name.

Used by scripts/mdns-live-check.sh to see JDNSSmDNS give way: whenever a
query (such as a probe) asks for NAME, this multicasts an answer saying
NAME is at ADDRESS, as the real owner would.  Standard library only.

Usage: mdns-defender.py NAME ADDRESS     (runs until killed)
"""

import socket
import struct
import sys

GROUP = "224.0.0.251"
PORT = 5353
TYPE_A = 1
TYPE_ANY = 255
CACHE_FLUSH = 0x8000


def encode_name(name):
    """'a.local' becomes b'\\x01a\\x05local\\x00'."""
    out = b""
    for label in name.rstrip(".").split("."):
        out += bytes([len(label)]) + label.encode("ascii")
    return out + b"\x00"


def first_question(packet):
    """The first question's (name, type) in a query, or None for anything else."""
    if len(packet) < 12:
        return None
    flags, questions = struct.unpack("!2xHH6x", packet[:12])
    if flags & 0x8000 or questions == 0:  # a response, or no question
        return None
    labels = []
    position = 12
    while position < len(packet):
        length = packet[position]
        if length == 0:
            break
        if length & 0xC0:  # compressed: never used for a query's first name
            return None
        labels.append(packet[position + 1:position + 1 + length].decode("ascii", "replace"))
        position += 1 + length
    if position + 5 > len(packet):
        return None
    (qtype,) = struct.unpack("!H", packet[position + 1:position + 3])
    return ".".join(labels).lower(), qtype


def answer(name, address):
    """A response saying name is at address: ID 0, QR and AA set, one answer."""
    header = struct.pack("!HHHHHH", 0, 0x8400, 0, 1, 0, 0)
    record = encode_name(name) + struct.pack("!HHIH", TYPE_A, 1 | CACHE_FLUSH, 120, 4)
    return header + record + socket.inet_aton(address)


def main():
    name, address = sys.argv[1].lower(), sys.argv[2]
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    # Share port 5353 with the system's mDNS daemon and with JDNSSmDNS.
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    if hasattr(socket, "SO_REUSEPORT"):
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
    sock.bind(("", PORT))
    membership = socket.inet_aton(GROUP) + socket.inet_aton("0.0.0.0")
    sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, membership)
    sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 255)
    print("defending", name, "as", address, flush=True)

    while True:
        packet, _ = sock.recvfrom(9000)
        question = first_question(packet)
        if question and question[0] == name and question[1] in (TYPE_A, TYPE_ANY):
            sock.sendto(answer(name, address), (GROUP, PORT))


if __name__ == "__main__":
    main()
