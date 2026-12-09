#!/usr/bin/env python3
"""Match outbound TLS connections. Application bytes stay inside the paired endpoints' TLS session."""
import argparse
import asyncio
from collections import defaultdict
from contextlib import suppress
from dataclasses import dataclass
import hmac
import os
import re
import ssl


@dataclass
class Slot:
    reader: asyncio.StreamReader
    writer: asyncio.StreamWriter
    joined: asyncio.Event
    done: asyncio.Event


class Relay:
    def __init__(self, secret):
        self.secret = secret
        self.waiting = defaultdict(list)
        self.connections = 0

    async def accept(self, reader, writer):
        self.connections += 1
        try:
            if self.connections > 128:
                return
            line = await asyncio.wait_for(reader.readline(), 8)
            parts = line.decode("ascii").strip().split(" ")
            if len(parts) < 2 or not re.fullmatch(r"[0-9a-f]{64}", parts[1]):
                return
            role, ticket = parts[:2]
            if role == "WAIT" and len(parts) == 3 and hmac.compare_digest(parts[2], self.secret):
                await self.register(ticket, reader, writer)
            elif role == "JOIN" and len(parts) == 2:
                await self.join(ticket, reader, writer)
            else:
                writer.write(b"DENIED\n")
                await writer.drain()
        except (OSError, ValueError, TimeoutError, asyncio.IncompleteReadError):
            pass
        finally:
            self.connections -= 1
            writer.close()
            with suppress(OSError, TimeoutError):
                await asyncio.wait_for(writer.wait_closed(), 2)

    async def register(self, ticket, reader, writer):
        slots = self.waiting[ticket]
        if len(slots) >= 12:
            return
        slot = Slot(reader, writer, asyncio.Event(), asyncio.Event())
        slots.append(slot)
        try:
            writer.write(b"READY\n")
            await writer.drain()
            try:
                await asyncio.wait_for(slot.joined.wait(), 70)
            except TimeoutError:
                writer.write(b"IDLE\n")
                await writer.drain()
                return
            await slot.done.wait()
        finally:
            if slot in slots:
                slots.remove(slot)
            if not slots and self.waiting.get(ticket) is slots:
                del self.waiting[ticket]

    async def join(self, ticket, reader, writer):
        slots = self.waiting.get(ticket, [])
        while slots:
            slot = slots.pop(0)
            if not slot.reader.at_eof() and not slot.writer.is_closing():
                break
        else:
            writer.write(b"OFFLINE\n")
            await writer.drain()
            return
        slot.joined.set()
        tasks = []
        try:
            for end in (slot.writer, writer):
                end.write(b"GO\n")
                await end.drain()
            tasks = [asyncio.create_task(self.copy(reader, slot.writer)),
                     asyncio.create_task(self.copy(slot.reader, writer))]
            await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
        finally:
            for task in tasks:
                task.cancel()
            await asyncio.gather(*tasks, return_exceptions=True)
            slot.done.set()

    @staticmethod
    async def copy(reader, writer):
        while block := await reader.read(65536):
            writer.write(block)
            await writer.drain()


async def run(args):
    secret = os.environ.get("LEX_RELAY_SECRET", "")
    if len(secret) < 32 or not secret.isascii() or any(c.isspace() for c in secret):
        raise SystemExit("Set LEX_RELAY_SECRET to a random ASCII secret of at least 32 characters")
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(args.cert, args.key)
    relay = Relay(secret)
    server = await asyncio.start_server(relay.accept, args.bind, args.port, ssl=tls, limit=4096,
                                        ssl_handshake_timeout=8)
    async with server:
        await server.serve_forever()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--bind", default="0.0.0.0")
    parser.add_argument("--port", default=443, type=int)
    parser.add_argument("--cert", required=True)
    parser.add_argument("--key", required=True)
    asyncio.run(run(parser.parse_args()))
