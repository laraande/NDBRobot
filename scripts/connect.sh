#!/bin/bash
# Connect to the robot. Run this first, every session.
#
# Two ways in:
#   USB-C cable from the laptop to the Control Hub -- nothing to do, and the
#     laptop's Wi-Fi stays free for internet. Preferred.
#   The robot's Wi-Fi -- this script makes the adb connection.
source "$(dirname "$0")/common.sh"

if [ -n "$HUB_USB" ]; then
  say "Connected to the Control Hub by USB ($HUB_USB)."
  exit 0
fi

adb disconnect "$HUB_WIFI" >/dev/null 2>&1 || true
adb connect "$HUB_WIFI"
sleep 1

if [ "$(adb -s "$HUB_WIFI" get-state 2>/dev/null)" != "device" ]; then
  die "Could not connect.

  By USB: plug a USB-C data cable into the Control Hub's USB-C port.
          (A charge-only cable shows nothing at all.)
  By Wi-Fi:
  1. Is the laptop on the robot's Wi-Fi? (7593-A-RC)
  2. Is the Control Hub on?
  3. Still stuck: run 'adb kill-server' and try again."
fi

say "Connected to the Control Hub over Wi-Fi."
