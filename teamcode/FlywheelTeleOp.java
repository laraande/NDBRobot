package org.firstinspires.ftc.teamcode;

import com.qualcomm.hardware.lynx.LynxModule;
import com.qualcomm.robotcore.eventloop.opmode.LinearOpMode;
import com.qualcomm.robotcore.eventloop.opmode.TeleOp;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.qualcomm.robotcore.hardware.DcMotorSimple;
import com.qualcomm.robotcore.hardware.VoltageSensor;
import com.qualcomm.robotcore.util.ElapsedTime;

/**
 * Competition TeleOp for the flywheel robot: driving + flywheel shooter.
 *
 * Replaces the catapult TeleOp (now in archive/catapult-2026/). Driving is
 * unchanged from that version.
 *
 * The flywheel runs under VELOCITY control: the code asks for a speed in RPM
 * and the hub uses the motor's encoder to hold it, whatever the battery is
 * doing. So the encoder cable on the flywheel motor is REQUIRED.
 *
 * GAMEPAD 1 (driver)
 *   left stick        drive / strafe
 *   right stick X     turn
 *   right trigger     HOLD for slow mode (left bumper does the same)
 *   back              toggle field-centric / robot-centric (starts robot-centric)
 *   start             re-zero the heading (point the robot downfield first)
 *
 * GAMEPAD 2 (operator)
 *   right bumper      flywheel ON / OFF at the target speed
 *   dpad up / down    target speed +/- RPM_STEP (tuning, shown on screen)
 *   B                 flywheel STOP - overrides everything
 *   Y (hold)          MAX SPEED TEST: full power, shows the real top speed.
 *                     Testing only, with nothing loaded. Release to go back.
 *   A                 reserved for the FEEDER (not built yet, does nothing)
 *
 * The screen also measures each shot: how far the speed dipped when a ball
 * went through, and how long the wheel took to get back to READY. Use those
 * to choose a speed (docs/FLYWHEEL-TUNING.md).
 *
 * The target speed resets every time the op mode starts. When you find a good
 * one, write it into TARGET_RPM below and rebuild.
 */
@TeleOp(name = "1 Competition Flywheel", group = "Competition")
public class FlywheelTeleOp extends LinearOpMode {

    // ===================== DRIVE =====================
    // Carried over unchanged from the catapult TeleOp, where they were tuned
    // with the driver on 2026-11-13. See the archived CompetitionTeleOp.java
    // for the history behind each number.

    /** Normal driving speed. Not 1.00: at full power the wheels just spin. */
    static final double DRIVE_FULL = 0.75;
    /** Turning is capped harder than driving; mecanum turns feel twitchy. */
    static final double TURN_SCALE = 0.60;
    /** Slow-mode multiplier, while gamepad 1 right trigger or left bumper is held. */
    static final double DRIVE_SLOW = 0.35;
    /** How far the right trigger must be pulled to count as "held". */
    static final double SLOW_TRIGGER = 0.5;
    /** Stick movement below this is treated as zero (drift and thumb rest). */
    static final double STICK_DEADZONE = 0.08;
    /** Start in robot-centric. Gamepad 1 BACK toggles this during the match. */
    static final boolean START_FIELD_CENTRIC = false;

    // =================== FLYWHEEL (tune these) ===================
    // Motor: goBILDA Yellow Jacket 6000 RPM (5203 series, 1:1, no gearbox),
    // on Expansion Hub port 0, configured as "goBILDA 5202/3/4 series" and
    // named "flywheel".

    /**
     * Which way is "shooting". NOT YET CHECKED ON THE ROBOT. Spin it up with
     * nothing loaded: if the wheel turns the wrong way for a shot, change
     * this to REVERSE and rebuild.
     */
    static final DcMotorSimple.Direction FLYWHEEL_DIR = DcMotorSimple.Direction.FORWARD;

    /**
     * Encoder ticks per motor revolution. The 6000 RPM Yellow Jacket has no
     * gearbox, so this is the bare motor's 28. A different gear ratio means
     * a different number: check the motor's goBILDA page.
     */
    static final double TICKS_PER_REV = 28;

    /**
     * Starting speed. A GUESS, not measured: about half the motor's top
     * speed, so the first spin-up is gentle. Tune with dpad up/down.
     */
    static final double TARGET_RPM = 3000;
    /** How much dpad up/down changes the target. */
    static final double RPM_STEP = 250;
    static final double MIN_RPM = 500;
    /**
     * Highest target allowed. The motor's free speed is about 6000 RPM, but
     * velocity control needs headroom to correct when a game piece slows the
     * wheel, and a tired battery lowers the real top speed. Above about 5000
     * the wheel may never actually reach the target.
     */
    static final double MAX_RPM = 5000;

    /**
     * The flywheel counts as "ready" when it is within this many RPM of the
     * target. The screen shows READY. When a feeder is added, it should only
     * fire while this is true.
     */
    static final double READY_TOLERANCE_RPM = 100;

    /**
     * A drop of more than this below the target, after the wheel was READY,
     * counts as a ball going through. Bigger than READY_TOLERANCE_RPM so
     * normal wobble at speed is not mistaken for a shot.
     */
    static final double SHOT_DIP_RPM = 150;

    /** Telemetry refresh, fast enough to watch the speed settle. */
    static final int TELEMETRY_MS = 100;

    // =====================================================================

    private DcMotorEx flywheel;
    private VoltageSensor battery;

    private boolean flywheelOn = false;
    private double targetRpm = TARGET_RPM;

    // --- Max speed test (gamepad 2 Y) ---
    private boolean maxTest = false;
    private double maxTestPeakRpm = 0;
    private String maxTestResult = "not run yet (hold Y)";

    // --- Shot measurement ---
    /** Times spin-up from the moment the flywheel is turned on or retargeted. */
    private final ElapsedTime spinUpTimer = new ElapsedTime();
    /** Times one dip, from the ball arriving until the wheel is READY again. */
    private final ElapsedTime dipTimer = new ElapsedTime();
    private boolean spinningUp = false;
    private boolean inDip = false;
    private double dipLowestRpm = 0;
    private String spinUpResult = "-";
    private String lastShotResult = "none yet";
    private int shotCount = 0;

    @Override
    public void runOpMode() {
        MecanumDrive drive = new MecanumDrive(hardwareMap, START_FIELD_CENTRIC);

        flywheel = hardwareMap.get(DcMotorEx.class, "flywheel");
        flywheel.setDirection(FLYWHEEL_DIR);
        flywheel.setMode(DcMotor.RunMode.STOP_AND_RESET_ENCODER);
        // The hub's own velocity control loop, using the encoder.
        flywheel.setMode(DcMotor.RunMode.RUN_USING_ENCODER);
        // FLOAT, not BRAKE: a 6000 RPM wheel stopped hard throws its energy
        // back into the motor and the mounting. Let it coast down.
        flywheel.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.FLOAT);

        battery = hardwareMap.voltageSensor.iterator().next();

        // One bulk read per loop instead of a separate call per sensor.
        for (LynxModule hub : hardwareMap.getAll(LynxModule.class)) {
            hub.setBulkCachingMode(LynxModule.BulkCachingMode.AUTO);
        }

        telemetry.setMsTransmissionInterval(TELEMETRY_MS);
        telemetry.addLine("Ready. Keep hands clear of the flywheel.");
        telemetry.addData("Battery", "%.2f V", battery.getVoltage());
        telemetry.addLine("GP2 right bumper = flywheel on/off, B = stop");
        telemetry.update();

        waitForStart();

        // Previous-frame button states, for rising-edge detection.
        boolean pRB = false, pUp = false, pDown = false;
        boolean wasOn = false;
        double lastTarget = targetRpm;
        boolean pBack = false, pStart = false;

        // Everything from here to the finally block must stay non-blocking.
        try {
            while (opModeIsActive()) {

                // ---------- DRIVE (gamepad 1) ----------
                if (gamepad1.back && !pBack) {
                    drive.setFieldCentric(!drive.isFieldCentric());
                }
                if (gamepad1.start && !pStart) {
                    drive.resetHeading();
                }
                pBack = gamepad1.back;
                pStart = gamepad1.start;

                boolean slowRequested =
                        gamepad1.right_trigger > SLOW_TRIGGER || gamepad1.left_bumper;
                double speed = slowRequested ? DRIVE_SLOW : DRIVE_FULL;
                drive.drive(shape(-gamepad1.left_stick_y),
                            shape(gamepad1.left_stick_x),
                            shape(gamepad1.right_stick_x) * TURN_SCALE,
                            speed);

                // ---------- FLYWHEEL (gamepad 2) ----------
                if (gamepad2.dpad_up && !pUp) {
                    targetRpm = Math.min(MAX_RPM, targetRpm + RPM_STEP);
                }
                if (gamepad2.dpad_down && !pDown) {
                    targetRpm = Math.max(MIN_RPM, targetRpm - RPM_STEP);
                }
                if (gamepad2.right_bumper && !pRB) {
                    flywheelOn = !flywheelOn;
                }
                pUp = gamepad2.dpad_up;
                pDown = gamepad2.dpad_down;
                pRB = gamepad2.right_bumper;

                // B always wins, and leaves the flywheel OFF until the
                // operator turns it on again with the right bumper.
                if (gamepad2.b) {
                    flywheelOn = false;
                }

                // Y held = full power, to find the real top speed. B still
                // wins: it is checked here as well as above.
                boolean wasMaxTest = maxTest;
                maxTest = gamepad2.y && !gamepad2.b;
                if (maxTest && !wasMaxTest) {
                    maxTestPeakRpm = 0;
                }

                if (maxTest) {
                    flywheel.setPower(1.0);
                } else if (flywheelOn) {
                    flywheel.setVelocity(rpmToTicksPerSec(targetRpm));
                } else {
                    flywheel.setPower(0);
                }

                double actualRpm = ticksPerSecToRpm(flywheel.getVelocity());
                boolean ready = flywheelOn && !maxTest
                        && Math.abs(actualRpm - targetRpm) <= READY_TOLERANCE_RPM;

                if (maxTest) {
                    maxTestPeakRpm = Math.max(maxTestPeakRpm, actualRpm);
                } else if (wasMaxTest) {
                    maxTestResult = String.format("%.0f RPM at %.1f V",
                            maxTestPeakRpm, battery.getVoltage());
                }

                // ---------- SHOT MEASUREMENT ----------
                // Turning on, changing the target, or coming out of the max
                // test all start a fresh spin-up, so the speed change they
                // cause is not counted as a shot.
                boolean freshStart = (flywheelOn && !wasOn)
                        || targetRpm != lastTarget || wasMaxTest;
                wasOn = flywheelOn;
                lastTarget = targetRpm;
                if (!flywheelOn || maxTest) {
                    spinningUp = false;
                    inDip = false;
                } else {
                    if (freshStart) {
                        spinUpTimer.reset();
                        spinningUp = true;
                        inDip = false;
                    }
                    if (spinningUp && ready) {
                        spinUpResult = String.format("%.1f s to %.0f RPM",
                                spinUpTimer.seconds(), targetRpm);
                        spinningUp = false;
                    }
                    if (!spinningUp && !inDip
                            && actualRpm < targetRpm - SHOT_DIP_RPM) {
                        inDip = true;
                        dipLowestRpm = actualRpm;
                        dipTimer.reset();
                    }
                    if (inDip) {
                        dipLowestRpm = Math.min(dipLowestRpm, actualRpm);
                        if (ready) {
                            shotCount++;
                            lastShotResult = String.format(
                                    "#%d dipped to %.0f (-%.0f), back in %.2f s",
                                    shotCount, dipLowestRpm,
                                    targetRpm - dipLowestRpm, dipTimer.seconds());
                            inDip = false;
                        }
                    }
                }

                // ---------- FEEDER (gamepad 2 A) ----------
                // Not built yet: it may be a motor or a servo. When it is:
                //   1. Add it to the robot configuration and look it up here,
                //      next to the flywheel.
                //   2. Fire on gamepad2.a, but ONLY while `ready` is true, so
                //      a game piece never meets a wheel still spinning up.
                //   3. Stop it in the finally block below with the flywheel.

                showTelemetry(drive, speed, actualRpm, ready);
            }
        } finally {
            // R10 / G403 / G404: nothing may be powered once the op mode ends,
            // including when it ends because of an exception or a stop press.
            drive.stop();
            flywheel.setPower(0);
        }
    }

    private void showTelemetry(MecanumDrive drive, double speed,
                               double actualRpm, boolean ready) {
        String status;
        if (maxTest) {
            status = "*** MAX SPEED TEST (full power) ***";
        } else if (!flywheelOn) {
            status = Math.abs(actualRpm) > 50 ? "OFF (coasting down)" : "OFF";
        } else {
            status = ready ? "READY" : (inDip ? "recovering..." : "spinning up...");
        }
        telemetry.addData("Flywheel", status);
        telemetry.addData("Target", "%.0f RPM  (dpad up/down)", targetRpm);
        telemetry.addData("Actual", "%.0f RPM", actualRpm);
        telemetry.addData("Spin-up", spinUpResult);
        telemetry.addData("Last shot", lastShotResult);
        telemetry.addData("Max test", maxTest
                ? String.format("peak %.0f RPM so far", maxTestPeakRpm)
                : maxTestResult);
        telemetry.addData("Feeder", "not fitted yet (A reserved)");
        telemetry.addData("Battery", "%.2f V", battery.getVoltage());
        telemetry.addData("Drive", "%s (%.2f), %s",
                speed < DRIVE_FULL ? "SLOW" : "normal", speed,
                drive.isFieldCentric() ? "field-centric" : "robot-centric");
        telemetry.addData("Heading", "%.0f deg (GP1 start to re-zero)", drive.getHeadingDeg());
        telemetry.update();
    }

    private static double rpmToTicksPerSec(double rpm) {
        return rpm * TICKS_PER_REV / 60.0;
    }

    private static double ticksPerSecToRpm(double ticksPerSec) {
        return ticksPerSec * 60.0 / TICKS_PER_REV;
    }

    /**
     * Small deadzone, then squared keeping the sign: fine control near centre,
     * full speed at full stick.
     */
    private double shape(double v) {
        if (Math.abs(v) < STICK_DEADZONE) return 0;
        return v * Math.abs(v);
    }
}
