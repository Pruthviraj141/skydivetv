"""Discover, pair and send a few TV commands. Run with .venv/bin/python tools/tv_test.py."""
import argparse
import asyncio
from pathlib import Path
from zeroconf import ServiceStateChange
from zeroconf.asyncio import AsyncServiceBrowser, AsyncServiceInfo, AsyncZeroconf
from androidtvremote2 import AndroidTVRemote, InvalidAuth

SERVICE = "_androidtvremote2._tcp.local."

async def discover(seconds: float):
    found = {}
    zc = AsyncZeroconf()
    async def resolve(name):
        info = AsyncServiceInfo(SERVICE, name)
        if await info.async_request(zc.zeroconf, 3000):
            addresses = info.parsed_addresses()
            if addresses:
                found[name] = addresses[0]
                print(f"Found {name}: {addresses[0]}:{info.port}")
    def changed(z, kind, name, state):
        if state is ServiceStateChange.Added:
            asyncio.create_task(resolve(name))
    browser = AsyncServiceBrowser(zc.zeroconf, [SERVICE], handlers=[changed])
    try:
        await asyncio.sleep(seconds)
    finally:
        await browser.async_cancel()
        await zc.async_close()
    return found

async def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--host", help="IP fallback")
    parser.add_argument("--seconds", type=float, default=5)
    args = parser.parse_args()
    devices = await discover(args.seconds)
    if args.host:
        host = args.host
    elif len(devices) == 1:
        host = next(iter(devices.values()))
    elif devices:
        names = list(devices)
        host = devices[names[int(input("Device number (0-based): "))]]
    else:
        host = input("TV IP: ").strip()
    if not host:
        return
    directory = Path.home() / ".skydivetv"
    directory.mkdir(mode=0o700, exist_ok=True)
    remote = AndroidTVRemote("SkyDiveTV test", str(directory / "cert.pem"), str(directory / "key.pem"), host)
    if await remote.async_generate_cert_if_missing():
        print("New certificate created")
        await remote.async_start_pairing()
        await remote.async_finish_pairing(input("TV pairing code: ").strip())
    try:
        await remote.async_connect()
    except InvalidAuth:
        await remote.async_start_pairing()
        await remote.async_finish_pairing(input("TV pairing code: ").strip())
        await remote.async_connect()
    print("Connected; sending Home and D-pad Right")
    remote.send_key_command("HOME")
    await asyncio.sleep(1)
    remote.send_key_command("DPAD_RIGHT")
    await asyncio.sleep(1)
    remote.disconnect()

if __name__ == "__main__":
    asyncio.run(main())
