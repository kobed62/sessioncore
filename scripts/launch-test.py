#!/usr/bin/env python3
"""Start the SessionCore development server and optional GUI test clients."""

from __future__ import annotations

import argparse
import os
import socket
import subprocess
import sys
import tempfile
import time
from pathlib import Path


SCENARIOS = (
    "clean",
    "active-state",
    "corrupt-state",
    "unsupported-schema",
    "missing-state-with-backup",
    "corrupt-state-with-backup",
    "orphan-temp",
    "invalid-config",
)
CLIENTS = ("Alice", "Bob", "Charlie", "Dana")


def gradle_command(repo_root: Path, *arguments: str) -> list[str]:
    wrapper = repo_root / ("gradlew.bat" if os.name == "nt" else "gradlew")
    command = [str(wrapper), *arguments]
    if os.name == "nt":
        return ["cmd.exe", "/d", "/c", subprocess.list2cmdline(command)]
    return command


def run_gradle(repo_root: Path, *arguments: str) -> None:
    subprocess.run(gradle_command(repo_root, *arguments), cwd=repo_root, check=True)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Launch SessionCore test server and up to four GUI clients."
    )
    parser.add_argument("--clients", type=int, default=4, help="total profiles, 1–9 (default: 4)")
    parser.add_argument("--scenario", choices=SCENARIOS, help="use a fresh isolated server fixture")
    return parser.parse_args()


def port_is_open(port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as connection:
        connection.settimeout(0.25)
        return connection.connect_ex(("127.0.0.1", port)) == 0


def wait_for_server(
    server: subprocess.Popen[bytes], log_path: Path, initial_size: int, port: int
) -> bool:
    deadline = time.monotonic() + 240
    while time.monotonic() < deadline:
        if server.poll() is not None:
            print(f"Server exited before becoming ready. Check {log_path}.", file=sys.stderr)
            return False
        try:
            contents = log_path.read_text(encoding="utf-8", errors="replace")
            if len(contents) < initial_size:
                initial_size = 0
            if "Server runtime started (" in contents[initial_size:] and port_is_open(port):
                return True
        except FileNotFoundError:
            pass
        time.sleep(1)
    print(f"Server did not become ready in 240 seconds. Check {log_path}.", file=sys.stderr)
    return False


def main() -> int:
    args = parse_args()
    if args.clients < 1 or args.clients > (4 if args.scenario else 9):
        limit = "1–4 in scenario mode" if args.scenario else "1–9"
        print(f"--clients must be {limit}.", file=sys.stderr)
        return 2

    repo_root = Path(__file__).resolve().parent.parent
    port = 25566 if args.scenario else 25565
    if port_is_open(port):
        print(f"Port {port} is already in use.", file=sys.stderr)
        return 1

    run_root: Path | None = None
    gradle_properties: list[str] = []
    if args.scenario:
        (repo_root / "run").mkdir(parents=True, exist_ok=True)
        run_root = Path(tempfile.mkdtemp(prefix="m8-manual.", dir=repo_root / "run"))
        gradle_properties = [f"-PsessioncoreM8RunDir={run_root}"]
        print(f"Preparing '{args.scenario}' in isolated directory: {run_root}")
        run_gradle(
            repo_root,
            "--console=plain",
            *gradle_properties,
            f"-PsessioncoreM8Scenario={args.scenario}",
            "prepareM8FaultFixture",
        )
        server_log = run_root / "server/logs/latest.log"
        server_arguments = [*gradle_properties, "--console=plain", "runM8Server"]
    else:
        run_root = None
        server_log = repo_root / "run/logs/latest.log"
        server_arguments = ["runServer"]

    try:
        initial_size = server_log.stat().st_size
    except FileNotFoundError:
        initial_size = 0

    print("Starting server. Its console will remain interactive in this terminal.", flush=True)
    server = subprocess.Popen(gradle_command(repo_root, *server_arguments), cwd=repo_root)
    clients: list[subprocess.Popen[bytes]] = []
    try:
        if not wait_for_server(server, server_log, initial_size, port):
            server.terminate()
            return 1

        gui_count = min(args.clients, len(CLIENTS))
        print(f"Server ready on 127.0.0.1:{port}. Launching {gui_count} GUI client(s).")
        for index in range(gui_count):
            client_number = index + 1
            client_root = run_root if run_root is not None else repo_root / "run"
            log_path = client_root / f"client{client_number}/launcher-output.log"
            log_path.parent.mkdir(parents=True, exist_ok=True)
            client_arguments = ["--console=plain", *gradle_properties, f"runClient{client_number}"]
            with log_path.open("wb") as log_file:
                clients.append(
                    subprocess.Popen(
                        gradle_command(repo_root, *client_arguments),
                        cwd=repo_root,
                        stdin=subprocess.DEVNULL,
                        stdout=log_file,
                        stderr=subprocess.STDOUT,
                    )
                )
            time.sleep(2)

        client_root = run_root if run_root is not None else repo_root / "run"
        print(f"Client launcher logs: {client_root}/clientN/launcher-output.log")
        if args.scenario:
            print(f"Fixture path: {run_root}/server/world/sessioncore (retained for inspection).")
        else:
            offline_count = args.clients - gui_count
            print(f"Requested profiles: {args.clients} = {gui_count} GUI + {offline_count} offline role candidate(s).")
            print("Arrange client windows manually. As Alice OP, use /session reset, then /duo pair-random [seconds].")
            if offline_count >= 2:
                print(f"Add offline candidates with /duo pair-test-roster {offline_count} [seconds].")
        print("Enter server commands without a leading slash. Stop with 'stop' or Ctrl+C.", flush=True)
        return server.wait()
    except KeyboardInterrupt:
        print("\nStopping test processes...", flush=True)
        return 130
    finally:
        for client in clients:
            if client.poll() is None:
                client.terminate()
        if server.poll() is None:
            server.terminate()


if __name__ == "__main__":
    raise SystemExit(main())
