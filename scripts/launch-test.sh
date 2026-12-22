#!/usr/bin/env bash
set -Eeuo pipefail
repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
scenario=
clients=4
layout_slots=
usage() {
	cat <<'HELP'
Usage:
  scripts/launch-test.sh [--clients 1-9] [--layout-slots 1-4]
  scripts/launch-test.sh --scenario NAME [--clients 1-4] [--layout-slots 1-4]
  scripts/launch-test.sh TEST_PLAYER_COUNT

Default mode starts the localhost development server on port 25565, launches up to
four GUI clients, and treats extra profiles as offline role candidates.
Scenario mode starts an isolated server on port 25566 in run/m8-manual.*.
Scenarios: clean, active-state, corrupt-state, unsupported-schema,
missing-state-with-backup, corrupt-state-with-backup, orphan-temp, invalid-config.
Requires KDE Plasma/KWin, qdbus6, xterm, ss, and rg.
HELP
}
if (($# == 1)) && [[ "$1" =~ ^[1-9]$ ]]; then clients="$1"; shift; fi
while (($#)); do
	case "$1" in
		--scenario) (($# >= 2)) || { usage >&2; exit 2; }; scenario="$2"; shift 2 ;;
		--clients) (($# >= 2)) || { usage >&2; exit 2; }; clients="$2"; shift 2 ;;
		--layout-slots) (($# >= 2)) || { usage >&2; exit 2; }; layout_slots="$2"; shift 2 ;;
		-h|--help) usage; exit 0 ;;
		*) echo "Unknown option: $1" >&2; usage >&2; exit 2 ;;
	esac
done
if [[ -n "$scenario" ]]; then
	[[ "$clients" =~ ^[1-4]$ ]] || { echo "Scenario mode --clients must be 1–4." >&2; exit 2; }
	case "$scenario" in clean|active-state|corrupt-state|unsupported-schema|missing-state-with-backup|corrupt-state-with-backup|orphan-temp|invalid-config) ;; *) echo "Unknown scenario: $scenario" >&2; usage >&2; exit 2 ;; esac
else
	[[ "$clients" =~ ^[1-9]$ ]] || { echo "--clients must be 1–9." >&2; exit 2; }
fi
gui_count="$clients"; (( gui_count <= 4 )) || gui_count=4
[[ -n "$layout_slots" ]] || layout_slots="$gui_count"
[[ "$layout_slots" =~ ^[1-4]$ ]] || { echo "--layout-slots must be 1–4." >&2; exit 2; }
(( layout_slots >= gui_count )) || { echo "--layout-slots cannot be smaller than GUI client count ($gui_count)." >&2; exit 2; }
for executable in xterm qdbus6 ss rg; do command -v "$executable" >/dev/null 2>&1 || { echo "Required command not found: $executable (KDE Plasma/KWin launcher)." >&2; exit 1; }; done
port=25565; [[ -z "$scenario" ]] || port=25566
if ss -H -ltn "sport = :$port" | rg -q .; then echo "Port $port is already in use." >&2; exit 1; fi

grid_script="$(mktemp --suffix=.js sessioncore-grid.XXXXXX)"
grid_id=sessioncore-test-client-grid
trap 'rm -f -- "$grid_script"' EXIT
cat >"$grid_script" <<GRID
const requestedWindows = ${layout_slots};
const columns = Math.ceil(Math.sqrt(requestedWindows));
const rows = Math.ceil(requestedWindows / columns);
function arrangeMinecraftWindows() {
    const output = workspace.screens[0]; if (!output) return;
    const area = workspace.clientArea(KWin.MaximizeArea, output, workspace.currentDesktop);
    const windows = workspace.windowList().filter(w => w.normalWindow && /minecraft/i.test(w.caption))
        .sort((a,b) => String(a.caption).localeCompare(String(b.caption)) || a.internalId-b.internalId).slice(0,requestedWindows);
    windows.forEach((win,index) => {
        const col=index%columns,row=Math.floor(index/columns);
        const left=area.x+Math.floor(col*area.width/columns),top=area.y+Math.floor(row*area.height/rows);
        const right=area.x+Math.floor((col+1)*area.width/columns),bottom=area.y+Math.floor((row+1)*area.height/rows);
        win.output=output;if(win.fullScreen)win.fullScreen=false;workspace.setMaximize(win,false,false);
        win.geometry=Qt.rect(left,top,right-left,bottom-top);
    });
}
workspace.windowList().forEach(w => {if(w.captionChanged)w.captionChanged.connect(arrangeMinecraftWindows);});
workspace.windowAdded.connect(w => {if(w.captionChanged)w.captionChanged.connect(arrangeMinecraftWindows);arrangeMinecraftWindows();});
arrangeMinecraftWindows();
GRID
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.unloadScript "$grid_id" >/dev/null 2>&1 || true
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript "$grid_script" "$grid_id" >/dev/null
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.start >/dev/null

if [[ -n "$scenario" ]]; then
	mkdir -p "$repo_root/run"; run_root="$(mktemp -d "$repo_root/run/m8-manual.XXXXXX")"
	echo "Preparing '$scenario' in isolated directory: $run_root"
	"$repo_root/gradlew" --console=plain -PsessioncoreM8RunDir="$run_root" -PsessioncoreM8Scenario="$scenario" prepareM8FaultFixture
	server_log="$run_root/server/logs/latest.log"
	xterm -T "SessionCore Test Server ($scenario)" -e bash -lc 'cd -- "$1" && ./gradlew --console=plain -PsessioncoreM8RunDir="$2" runM8Server; status=$?; echo; echo "Server ended (status $status). Close this window when finished."; exec bash' bash "$repo_root" "$run_root" &
else
	run_root=
	server_log="$repo_root/run/logs/latest.log"; previous_log_mtime=0
	[[ ! -f "$server_log" ]] || previous_log_mtime="$(stat -c %Y "$server_log")"
	xterm -T 'SessionCore Dev Server' -e bash -lc 'cd -- "$1" && ./gradlew runServer; status=$?; echo; echo "Server ended (status $status). Close this window when finished."; exec bash' bash "$repo_root" &
fi
server_terminal_pid=$!; ready=0
for _ in $(seq 1 240); do
	if ! kill -0 "$server_terminal_pid" 2>/dev/null; then echo "Server terminal closed early. Check $server_log." >&2; exit 1; fi
	if [[ -f "$server_log" ]] && rg -q 'Done \(' "$server_log"; then
		if [[ -n "$scenario" ]] || [[ "$(stat -c %Y "$server_log")" -gt "$previous_log_mtime" ]]; then ready=1; break; fi
	fi
	sleep 1
done
if [[ "$ready" -ne 1 ]]; then echo "Server did not become ready in 240 seconds. Check $server_log." >&2; exit 1; fi

echo "Server ready on 127.0.0.1:$port. Launching $gui_count GUI client(s)."
for client_number in $(seq 1 "$gui_count"); do
	client_log="${run_root:-$repo_root/run}/client${client_number}/launcher-output.log"
	mkdir -p "$(dirname -- "$client_log")"
	gradle_args=(--console=plain); [[ -z "$scenario" ]] || gradle_args+=(-PsessioncoreM8RunDir="$run_root")
	(cd "$repo_root" && exec ./gradlew "${gradle_args[@]}" "runClient${client_number}") >"$client_log" 2>&1 &
	sleep 2
done
echo "Client launch logs: ${run_root:-$repo_root/run}/clientN/launcher-output.log"
if [[ -n "$scenario" ]]; then
	echo "Fixture path: $run_root/server/world/sessioncore (retained for inspection)."
else
	offline_count=$((clients-gui_count)); echo "Tiled $gui_count GUI clients in a ${layout_slots}-slot grid."
	echo "Requested total profiles: $clients = $gui_count GUI + $offline_count offline role candidate(s)."
	echo "As Alice OP, run /session reset, then /duo pair-random [seconds]."
	if ((offline_count >= 2)); then echo "Add the $offline_count offline role candidates with /duo pair-test-roster $offline_count [seconds]."; fi
	echo "Offline candidates count toward role selection but do not log in or render."
fi
