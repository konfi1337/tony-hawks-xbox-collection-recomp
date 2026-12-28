#!/usr/bin/env python3
"""Private THUG2 two-player room rendezvous and IPv4 UDP relay."""

import argparse
from dataclasses import dataclass, field
import secrets
import socket
import time

ALPHABET = frozenset(b"0123456789ABCDEFGHJKMNPQRSTVWXYZ")
TTL = 45
MAX_ROOMS = 512
MAX_PAYLOAD = 1000


@dataclass
class Peer:
    key: bytes
    address: tuple[str, int]
    seen: float
    budget: float = 240.0
    budget_time: float = field(default_factory=time.monotonic)

    def can_forward(self, now):
        self.budget = min(240.0, self.budget + 150.0 * (now - self.budget_time))
        self.budget_time = now
        if self.budget < 1:
            return False
        self.budget -= 1
        return True


@dataclass
class Room:
    token: bytes = field(default_factory=lambda: secrets.token_bytes(16))
    peers: dict[int, Peer] = field(default_factory=dict)


class Relay:
    def __init__(self, send, relay_only=False):
        self.rooms = {}
        self.tokens = {}
        self.send = send
        self.relay_only = relay_only

    def expire(self, now):
        for code, room in list(self.rooms.items()):
            if any(now - peer.seen > TTL for peer in room.peers.values()):
                del self.rooms[code]
                del self.tokens[room.token]

    def register(self, packet, address, now):
        role, code, key = packet[4], packet[5:13], packet[13:]
        if role not in (1, 2) or not all(c in ALPHABET for c in code):
            return
        room = self.rooms.get(code)
        if room is None:
            if role != 1 or len(self.rooms) >= MAX_ROOMS:
                return
            room = self.rooms[code] = Room()
            self.tokens[room.token] = room
        peer = room.peers.get(role)
        if peer is not None and not secrets.compare_digest(peer.key, key):
            return
        other = room.peers.get(3 - role)
        if other is not None and address == other.address:
            return
        moved = peer is None or peer.address != address
        if peer is None:
            peer = room.peers[role] = Peer(key, address, now)
        peer.address, peer.seen = address, now
        if other is None:
            self.send(b"T2WT" + key, address)
            return
        self.pair(room, peer, other)
        if moved:
            self.pair(room, other, peer)

    def pair(self, room, recipient, other):
        ip, port = ("0.0.0.0", 0) if self.relay_only else other.address
        self.send(b"T2PR" + recipient.key + room.token + socket.inet_aton(ip) +
                  port.to_bytes(2, "big"), recipient.address)

    def receive(self, packet, address, now):
        if len(packet) == 29 and packet[:4] == b"T2RG":
            self.register(packet, address, now)
        elif 20 < len(packet) <= 20 + MAX_PAYLOAD and packet[:4] == b"T2DT":
            room = self.tokens.get(packet[4:20])
            if not room or len(room.peers) != 2:
                return
            for role, peer in room.peers.items():
                if address == peer.address and peer.can_forward(now):
                    self.send(packet, room.peers[3 - role].address)
                    return


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bind", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=42428)
    parser.add_argument("--relay-only", action="store_true", help="Disable direct probes for testing")
    args = parser.parse_args()
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.bind((args.bind, args.port))
        sock.settimeout(1.0)

        def send(packet, target):
            try:
                sock.sendto(packet, target)
            except OSError:
                pass  # The clients retransmit.

        relay = Relay(send, args.relay_only)
        print(f"THUG2 relay listening on {args.bind}:{args.port}/udp", flush=True)
        sweep = time.monotonic()
        while True:
            try:
                packet, addr = sock.recvfrom(1021)
            except TimeoutError:
                packet = b""
            now = time.monotonic()
            if now >= sweep:
                relay.expire(now)
                sweep = now + 1.0
            if packet:
                relay.receive(packet, addr, now)


if __name__ == "__main__":
    main()
