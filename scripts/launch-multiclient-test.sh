#!/usr/bin/env bash
set -Eeuo pipefail

repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"

usage() {
	cat <<'EOF'
Usage: scripts/launch-multiclient-test.sh TEST_PLAYER_COUNT

Starts the development server and up to four Fabric GUI clients (1–9 total test profiles).
The first four profiles are Alice–Dana. Remaining profiles are offline test roster
players, so they do not consume client rendering/CPU or appear online in Minecraft.
EOF
}

if [[ $# -ne 1 ]]; then
	usage >&2
	exit 2
fi
test_player_count="$1"
if [[ ! "$test_player_count" =~ ^[1-9]$ ]]; then
	echo "TEST_PLAYER_COUNT must be an integer from 1 to 9." >&2
	exit 2
fi
gui_count="$test_player_count"
if (( gui_count > 4 )); then gui_count=4; fi
offline_count=$((test_player_count - gui_count))

for executable in xterm qdbus6 ss rg; do
	if ! command -v "$executable" >/dev/null 2>&1; then
		echo "Required command not found: $executable (this launcher uses KDE Plasma/KWin)." >&2
		exit 1
	fi
done

if ss -H -ltn 'sport = :25565' | rg -q .; then
	echo "Port 25565 is already in use. Stop that server before launching this test stack." >&2
	exit 1
fi

grid_script="$(mktemp --suffix=.js sessioncore-grid.XXXXXX)"
grid_id="sessioncore-client-grid"
cleanup() { rm -f -- "$grid_script"; }
trap cleanup EXIT

cat >"$grid_script" <<EOF
const requestedWindows = ${gui_count};
const columns = Math.ceil(Math.sqrt(requestedWindows));
const rows = Math.ceil(requestedWindows / columns);
function arrangeMinecraftWindows() {
    const output = workspace.screens[0];
    if (!output) return;
    const area = workspace.clientArea(KWin.MaximizeArea, output, workspace.currentDesktop);
    const windows = workspace.windowList()
        .filter((win) => win.normalWindow && /minecraft/i.test(win.caption))
        .sort((a, b) => String(a.caption).localeCompare(String(b.caption)) || a.internalId - b.internalId)
        .slice(0, requestedWindows);

    windows.forEach((win, index) => {
        const column = index % columns;
        const row = Math.floor(index / columns);
        const left = area.x + Math.floor(column * area.width / columns);
        const top = area.y + Math.floor(row * area.height / rows);
        const right = area.x + Math.floor((column + 1) * area.width / columns);
        const bottom = area.y + Math.floor((row + 1) * area.height / rows);
        win.output = output;
        if (win.fullScreen) win.fullScreen = false;
        workspace.setMaximize(win, false, false);
        win.geometry = Qt.rect(left, top, right - left, bottom - top);
    });
}

workspace.windowList().forEach((win) => {
    if (win.captionChanged) win.captionChanged.connect(arrangeMinecraftWindows);
});
workspace.windowAdded.connect((win) => {
    if (win.captionChanged) win.captionChanged.connect(arrangeMinecraftWindows);
    arrangeMinecraftWindows();
});
arrangeMinecraftWindows();
EOF

qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.unloadScript "$grid_id" >/dev/null 2>&1 || true
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript "$grid_script" "$grid_id" >/dev/null
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.start >/dev/null

server_log="$repo_root/run/logs/latest.log"
previous_log_mtime=0
if [[ -f "$server_log" ]]; then previous_log_mtime="$(stat -c %Y "$server_log")"; fi
xterm -T "SessionCore Dev Server" -e bash -lc \
	'cd -- "$1" && ./gradlew runServer; status=$?; echo; echo "Server process ended (status $status). Close this window when finished."; exec bash' \
	bash "$repo_root" &
server_terminal_pid=$!

ready=0
for _ in $(seq 1 240); do
	if ! kill -0 "$server_terminal_pid" 2>/dev/null; then
		echo "The server terminal closed before the server became ready. Check run/logs/latest.log." >&2
		exit 1
	fi
	if [[ -f "$server_log" ]] && [[ "$(stat -c %Y "$server_log")" -gt "$previous_log_mtime" ]] \
			&& rg -q 'Done \(' "$server_log"; then
		ready=1
		break
	fi
	sleep 1
done

if [[ "$ready" -ne 1 ]]; then
	echo "Server did not become ready within 240 seconds. Check the server terminal and run/logs/latest.log." >&2
	exit 1
fi

echo "Server ready. Launching $gui_count GUI client(s) into the local server."
for client_number in $(seq 1 "$gui_count"); do
	client_log="$repo_root/run/client${client_number}/launcher-output.log"
	mkdir -p -- "$(dirname -- "$client_log")"
	(
		cd -- "$repo_root"
		exec ./gradlew "runClient${client_number}" --console=plain
	) >"$client_log" 2>&1 &
	sleep 2
done

echo "Launched $gui_count GUI client(s). KWin is arranging them in a ${gui_count}-window grid."
echo "Client launch logs: run/clientN/launcher-output.log"
echo "As Alice OP, first run /session reset, then /duo pair-random for the online clients."
if (( offline_count >= 2 )); then
	echo "Then run /duo pair-test-roster $offline_count to add $offline_count offline role candidates (Test05 onward)."
elif (( offline_count == 1 )); then
	echo "One extra profile cannot form a duo; roles only select members of paired positive-time duos."
fi
echo "Offline test candidates count toward role selection, but do not appear online or render in the world."
