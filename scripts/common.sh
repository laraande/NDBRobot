# Shared settings and helpers for the robot scripts.
# Not run on its own. Each script starts with:
#
#     source "$(dirname "$0")/common.sh"
#
# Everything below exists so the individual scripts can read like a list of
# steps instead of a pile of adb incantations.

set -e
cd "$(dirname "$0")/.."

# ----- Where things are -----
HUB_WIFI=192.168.43.1:5555     # the Control Hub, over Wi-Fi
PORT=8080                     # the OnBot Java web server
TEAMCODE=/sdcard/FIRST/java/src/org/firstinspires/ftc/teamcode
JAVA_STATUS=/sdcard/FIRST/java/status
MATCHLOGS=/sdcard/FIRST/matchlogs
RC_APP=com.qualcomm.ftcrobotcontroller

# A Control Hub plugged into the laptop by USB-C is used in preference to
# Wi-Fi. That leaves the laptop's Wi-Fi free for school internet, which
# avoids tethering and its two-default-routes trouble altogether.
# USB devices are listed by serial number; Wi-Fi ones by address:port.
HUB_USB=$(adb devices -l 2>/dev/null \
          | awk '$2 == "device" && $1 !~ /:/ && /model:Control_Hub/ {print $1; exit}')
HUB=${HUB_USB:-$HUB_WIFI}

# ----- Talking to the robot -----

# Run a command on the robot and print the result.
#
# The </dev/null stops adb from swallowing this script's own input, and the
# tr removes the carriage returns Android adds to every line, which otherwise
# break string comparisons in confusing ways.
hub() {
  adb -s "$HUB" shell "$@" </dev/null | tr -d '\r'
}

# Copy a file to the robot.
hub_push() {
  adb -s "$HUB" push "$1" "$2" >/dev/null
}

# Save a source file into the robot's teamcode folder, for building.
#
# Goes through OnBot Java's own save endpoint, NOT adb push. Files written
# by adb push look fine to ls and md5sum, but the build service reads them
# as empty and "successfully" builds a 166-byte jar with nothing in it.
# See docs/TROUBLESHOOTING.md, "keeps saying BUILD PRODUCED AN EMPTY JAR".
#
# Needs hub_web to have been called first.
hub_save() {
  local code
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 20 -X POST \
           "$WEB/java/file/save" \
           --data-urlencode "f=/src/org/firstinspires/ftc/teamcode/$(basename "$1")" \
           --data-urlencode "data@$1")
  [ "$code" = "200" ] || die "Could not save $1 to the robot (HTTP $code).

Is the Robot Controller running on the hub? Try scripts/restart-robot-app.sh."
}

# Copy a file from the robot.
hub_pull() {
  adb -s "$HUB" pull -a "$1" "$2" >/dev/null
}

# Stop with a clear message if the robot is not reachable.
require_hub() {
  if [ "$(adb -s "$HUB" get-state 2>/dev/null)" != "device" ]; then
    echo "Not connected to the robot."
    echo
    echo "  By USB: is the cable in the Control Hub's USB-C port, and is it a"
    echo "          data cable? ('adb devices' should list it.)"
    echo "  By Wi-Fi:"
    echo "  1. Is the laptop on the robot's Wi-Fi?"
    echo "  2. Is the Control Hub on, and the Driver Hub showing Robot Connected?"
    echo "  3. Run scripts/connect.sh"
    exit 1
  fi
}

# Reach the hub's web server through the adb connection.
#
# Needed because a laptop tethered to a phone while on the robot's Wi-Fi has
# two default routes, and plain HTTP to 192.168.43.1 fails with "no route to
# host" even though ping and adb both work. adb's connection is unaffected,
# so we tunnel through it and talk to 127.0.0.1 instead.
hub_web() {
  adb -s "$HUB" forward "tcp:$PORT" "tcp:$PORT" >/dev/null
  WEB="http://127.0.0.1:$PORT"
}

# ----- Output -----
say()  { echo "$*"; }
warn() { echo; echo "$*"; }
die()  { echo; echo "$*"; exit 1; }
