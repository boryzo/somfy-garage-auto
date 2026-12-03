#!/usr/bin/env python3
"""CLI tool for testing Somfy TaHoma / Connectivity Kit API access via Overkiz."""

from __future__ import annotations

import argparse
import asyncio
import getpass
import json
import os
import sys
from pathlib import Path
from typing import Any

from dotenv import load_dotenv
from pyoverkiz.auth.credentials import SomfyTokenCredentials, UsernamePasswordCredentials
from pyoverkiz.client import OverkizClient
from pyoverkiz.enums import Server
from pyoverkiz.exceptions import OverkizError
from pyoverkiz.models import Action, Command, Device

SESSION_FILE = Path(__file__).resolve().parent / ".somfy_session.json"

GARAGE_UI_CLASSES = {
    "GarageDoor",
    "Gate",
    "ExteriorVenetianBlind",
    "Curtain",
    "RollerShutter",
}


def load_session_data() -> dict[str, Any] | None:
    """Load persisted Somfy token session if present."""
    if not SESSION_FILE.exists():
        return None
    try:
        return json.loads(SESSION_FILE.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return None


def save_session_data(data: dict[str, Any]) -> None:
    """Persist Somfy token session with owner-only file permissions."""
    SESSION_FILE.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    os.chmod(SESSION_FILE, 0o600)


def _persist_rotated_token(session_data: dict[str, Any]):
    async def _callback(new_refresh_token: str) -> None:
        session_data["refresh_token"] = new_refresh_token
        save_session_data(session_data)

    return _callback


def _parse_param(raw: str) -> int | float | bool | str:
    lowered = raw.lower()
    if lowered == "true":
        return True
    if lowered == "false":
        return False
    try:
        return int(raw)
    except ValueError:
        pass
    try:
        return float(raw)
    except ValueError:
        return raw


async def _create_client_from_session(server_key: str) -> OverkizClient:
    if server_key == "somfy":
        session_data = load_session_data()
        if session_data:
            creds = SomfyTokenCredentials(
                refresh_token=session_data["refresh_token"],
                site_oid=session_data["site_oid"],
                region=session_data["region"],
                gateway_id=session_data.get("gateway_id"),
                on_token_refresh=_persist_rotated_token(session_data),
            )
            client = OverkizClient(server=Server.SOMFY, credentials=creds)
            await client.login(register_event_listener=False)
            return client

    email = os.getenv("SOMFY_EMAIL")
    password = os.getenv("SOMFY_PASSWORD")
    if not email or not password:
        raise SystemExit(
            "Brak zapisanej sesji (.somfy_session.json) oraz brak SOMFY_EMAIL / SOMFY_PASSWORD.\n"
            "Uruchom najpierw: .venv/bin/python somfy_cli.py login"
        )

    server = Server.SOMFY if server_key == "somfy" else Server.SOMFY_EUROPE
    client = OverkizClient(
        server=server,
        credentials=UsernamePasswordCredentials(username=email, password=password),
    )
    await client.login(register_event_listener=False)
    return client


async def cmd_login(args: argparse.Namespace) -> int:
    load_dotenv()
    email = args.email or os.getenv("SOMFY_EMAIL") or input("Email konta Somfy: ").strip()
    password = args.password or os.getenv("SOMFY_PASSWORD") or getpass.getpass("Haslo Somfy: ")

    server = Server.SOMFY if args.server == "somfy" else Server.SOMFY_EUROPE
    creds = UsernamePasswordCredentials(username=email, password=password)

    async with OverkizClient(server=server, credentials=creds) as client:
        await client.login(register_event_listener=False)
        print("Logowanie udane!")

        if args.server == "somfy":
            if client.selected_gateway is None:
                gateways = await client.discover_gateways()
                if not gateways:
                    print("Nie znaleziono zadnej bramki na koncie.")
                    return 1
                print("\nDostepne bramki:")
                for idx, gw in enumerate(gateways, start=1):
                    print(
                        f"  [{idx}] gateway_id={gw.gateway_id} | label={gw.label} | "
                        f"country={gw.country} | home_id={gw.home_id}"
                    )
                if args.gateway_id:
                    chosen_id = args.gateway_id
                else:
                    choice = input(f"Wybierz numer bramki [1-{len(gateways)}]: ").strip()
                    chosen_id = gateways[int(choice) - 1].gateway_id
                client.select_gateway(chosen_id)

            token_creds = client.to_credentials()
            if isinstance(token_creds, SomfyTokenCredentials):
                session_data = {
                    "refresh_token": token_creds.refresh_token,
                    "site_oid": token_creds.site_oid,
                    "region": token_creds.region,
                    "gateway_id": token_creds.gateway_id,
                }
                save_session_data(session_data)
                print(f"Sesja OAuth zapisana w: {SESSION_FILE}")

        gateways_info = await client.get_gateways(refresh=True)
        print("\nPolaczone bramki:")
        for gw in gateways_info:
            print(
                f"  - id={gw.id} | type={gw.type} | mode={gw.mode} | alive={gw.alive} | "
                f"functions={gw.functions}"
            )

        devices = await client.get_devices(refresh=True)
        print(f"\nZnaleziono urzadzen: {len(devices)}")
        for dev in devices:
            print(f"  - {dev.label} [{dev.ui_class}] ({dev.device_url})")

    return 0


async def cmd_devices(args: argparse.Namespace) -> int:
    load_dotenv()
    async with await _create_client_from_session(args.server) as client:
        gateways = await client.get_gateways(refresh=True)
        print("Bramki:")
        for gw in gateways:
            print(f"  - {gw.id} (type={gw.type}, alive={gw.alive}, functions={gw.functions})")

        devices = await client.get_devices(refresh=True)
        print(f"\nUrzadzenia ({len(devices)}):")
        for dev in devices:
            cmds = [
                f"{cmd.command_name}({cmd.nparams})"
                for cmd in dev.definition.commands.values()
            ]
            states = {s.name: s.value for s in dev.states.values()}
            print(f"\n  Nazwa: {dev.label}")
            print(f"    device_url:        {dev.device_url}")
            print(f"    ui_class / widget: {dev.ui_class} / {dev.widget}")
            print(f"    controllable_name: {dev.controllable_name}")
            print(f"    available/enabled: {dev.available} / {dev.enabled}")
            print(f"    komendy:           {', '.join(cmds) if cmds else '(brak)'}")
            if states:
                print(f"    stany:             {json.dumps(states, ensure_ascii=False)}")
    return 0


def _pick_device(
    devices: list[Device],
    device_url: str | None,
    label: str | None,
) -> Device:
    if device_url:
        for dev in devices:
            if dev.device_url == device_url:
                return dev
        raise SystemExit(f"Nie znaleziono urzadzenia o device_url={device_url!r}")

    if label:
        matches = [dev for dev in devices if label.lower() in dev.label.lower()]
        if len(matches) == 1:
            return matches[0]
        if not matches:
            raise SystemExit(f"Nie znaleziono urzadzenia pasujacego do label={label!r}")
        raise SystemExit(
            "Pasuje wiele urzadzen; podaj --device-url:\n"
            + "\n".join(f"  - {d.label}: {d.device_url}" for d in matches)
        )

    garage_candidates = [
        d for d in devices if str(d.ui_class) in {"GarageDoor", "Gate"}
    ]
    if len(garage_candidates) == 1:
        return garage_candidates[0]

    controllable = [d for d in devices if len(d.definition.commands) > 0]
    if len(controllable) == 1:
        return controllable[0]

    raise SystemExit(
        "Nie mozna jednoznacznie wybrac bramy. Uzyj --device-url lub --label.\n"
        "Dostepne urzadzenia:\n"
        + "\n".join(f"  - {d.label} [{d.ui_class}]: {d.device_url}" for d in controllable)
    )


def _resolve_command_name(device: Device, requested: str) -> str:
    if device.supports_command(requested):
        return requested

    aliases = {
        "open": ["open", "up", "deploy", "cycle"],
        "close": ["close", "down", "undeploy", "cycle"],
        "stop": ["stop", "my"],
    }
    for candidate in aliases.get(requested, []):
        if device.supports_command(candidate):
            print(
                f"Uwaga: urzadzenie nie ma komendy {requested!r}, uzywam obslugiwanej komendy {candidate!r}."
            )
            return candidate

    supported = ", ".join(device.definition.commands.keys())
    raise SystemExit(
        f"Urzadzenie {device.label!r} nie obsluguje komendy {requested!r}.\n"
        f"Obslugiwane komendy: {supported}"
    )


async def cmd_action(args: argparse.Namespace, command_name: str) -> int:
    load_dotenv()
    async with await _create_client_from_session(args.server) as client:
        devices = await client.get_devices(refresh=True)
        device = _pick_device(devices, args.device_url, args.label)
        resolved = _resolve_command_name(device, command_name)
        params = [_parse_param(p) for p in args.param] if getattr(args, "param", None) else None

        action = Action(
            device_url=device.device_url,
            commands=[Command(name=resolved, parameters=params)],
        )
        exec_id = await client.execute_action_group(
            actions=[action],
            label=f"somfy_cli:{resolved}",
        )
        print(f"Wyslano komende {resolved!r} do {device.label!r} ({device.device_url})")
        print(f"exec_id: {exec_id}")

        if args.wait:
            for _ in range(30):
                execution = await client.get_current_execution(exec_id)
                if execution is None:
                    print("Wykonanie zakonczone (brak na liscie biezacych).")
                    break
                print(f"  status: {execution.state}")
                await asyncio.sleep(1)

    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="CLI do testowania API Somfy (Connectivity Kit / TaHoma)"
    )
    parser.add_argument(
        "--server",
        choices=["somfy", "somfy_europe"],
        default="somfy",
        help="Tryb auth Somfy (domyslnie 'somfy' z obsluga OAuth refresh tokena).",
    )
    sub = parser.add_subparsers(dest="subcommand", required=True)

    p_login = sub.add_parser("login", help="Zaloguj sie i zapisz sesje OAuth")
    p_login.add_argument("--email", help="Email konta Somfy")
    p_login.add_argument("--password", help="Haslo konta Somfy")
    p_login.add_argument("--gateway-id", help="Opcjonalne ID bramki przy wielu lokalizacjach")

    sub.add_parser("devices", help="Pokaz bramki, urzadzenia, komendy i stany")

    for name, help_text in [
        ("open", "Otworz brame"),
        ("close", "Zamknij brame"),
        ("stop", "Zatrzymaj brame"),
    ]:
        p = sub.add_parser(name, help=help_text)
        p.add_argument("--device-url", help="Dokladny device_url urzadzenia")
        p.add_argument("--label", help="Fragment nazwy urzadzenia")
        p.add_argument("--wait", action="store_true", help="Monitoruj status wykonania")

    p_exec = sub.add_parser("exec", help="Wyslij dowolna komende do urzadzenia")
    p_exec.add_argument("command", help="Nazwa komendy (np. open, close, cycle, setClosure)")
    p_exec.add_argument("--param", action="append", help="Parametr komendy (mozna powtorzyc)")
    p_exec.add_argument("--device-url", help="Dokladny device_url urzadzenia")
    p_exec.add_argument("--label", help="Fragment nazwy urzadzenia")
    p_exec.add_argument("--wait", action="store_true", help="Monitoruj status wykonania")

    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()

    try:
        if args.subcommand == "login":
            return asyncio.run(cmd_login(args))
        if args.subcommand == "devices":
            return asyncio.run(cmd_devices(args))
        if args.subcommand in {"open", "close", "stop"}:
            return asyncio.run(cmd_action(args, args.subcommand))
        if args.subcommand == "exec":
            return asyncio.run(cmd_action(args, args.command))
    except OverkizError as err:
        print(f"Blad API Overkiz/Somfy: {err}", file=sys.stderr)
        return 2
    except KeyboardInterrupt:
        return 130

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
