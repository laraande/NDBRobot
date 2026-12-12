# Flywheel tuning

How to choose the flywheel speed in **"1 Competition Flywheel"**
(`teamcode/FlywheelTeleOp.java`). The speed is the only setting that matters,
and the only way to find the right one is to shoot.

**Safety first.** Hands clear of the wheel whenever it is on. Turning it off
with the right bumper slows it to a stop in about a second (`STOPPING...`);
**B** stops it fastest (`STOPPING FAST (B)`). Wait for the screen to say `OFF`, not `STOPPING...` or
`OFF (coasting down)`, before touching it.

---

## 1. Find the real top speed

The motor is rated at 6000 RPM with nothing attached. Attached to a flywheel,
and on a tired battery, it does less. You need your actual number.

1. Nothing loaded. Start the op mode.
2. **Hold gamepad 2 Y** for about 5 seconds. This is full power.
3. Let go. The screen's **Max test** line shows the peak RPM and the battery
   voltage.
4. Do it on a **fresh** battery and again on a **tired** one (about 12 V).

| Battery (V) | Top speed (RPM) |
|---|---|
| | |
| | |

**Shoot at least 500 RPM below the tired-battery number.** The wheel needs
power in reserve to recover after each ball. The code will not let the
target go above `MAX_RPM` (5000); change that if your top speed says so.

---

## 2. Find the shooting speed

1. Mark one shooting spot on the floor. Shoot from exactly there.
2. Start at **2500 RPM** (dpad down from 3000 twice).
3. Wait for **READY**, then feed one ball by hand.
4. Shoot **3 to 5 balls** at each speed. One shot can be a fluke.
5. Go up 250 RPM (dpad up) and repeat.
6. Fill in the table. **Last shot** on the screen gives the dip and recovery.

| RPM | Short / In / Long | Dip (RPM) | Back in (s) | Battery (V) |
|---|---|---|---|---|
| 2500 | | | | |
| 2750 | | | | |
| 3000 | | | | |
| 3250 | | | | |
| 3500 | | | | |

7. Choose the **middle** of the speeds that score, not the edge. Then small
   differences between balls and batteries still score.
8. Write it into `TARGET_RPM` in `FlywheelTeleOp.java` and rebuild.

Shooting from more than one spot? Do the table for each. Preset speeds can
go on buttons later.

---

## What the numbers on screen mean

| Line | Means |
|---|---|
| **Spin-up** | Time from turning on (or changing speed) to READY. That is your wait at the start of a match. |
| **Last shot** | How low the wheel dropped as the ball went through, and how long until READY again. |
| **Max test** | The top speed from the last Y test, with the battery voltage. |

**Dip.** A big dip means the ball is taking a lot of the wheel's energy, so
shots vary more. A higher speed or a heavier wheel makes the dip smaller.

**Back in.** How fast you can fire again. When the feeder is built, it will
wait for READY between balls, so this is your rate of fire.

A shot is counted when the speed drops more than 150 RPM below the target
after the wheel was READY (`SHOT_DIP_RPM`). Bumping the wheel with your hand
counts as a shot too.
