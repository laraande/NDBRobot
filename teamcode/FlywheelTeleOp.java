package org.firstinspires.ftc.teamcode;

import com.qualcomm.hardware.lynx.LynxModule;
import com.qualcomm.robotcore.eventloop.opmode.LinearOpMode;
import com.qualcomm.robotcore.eventloop.opmode.TeleOp;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.qualcomm.robotcore.hardware.DcMotorSimple;
import com.qualcomm.robotcore.hardware.Servo;
import com.qualcomm.robotcore.hardware.VoltageSensor;
import com.qualcomm.robotcore.util.ElapsedTime;
import com.qualcomm.robotcore.util.RobotLog;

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
 *   right bumper      flywheel ON / OFF. OFF slows the wheel to a stop
 *                     smoothly in about STOP_RAMP_S seconds.
 *   dpad up / down    target speed +/- RPM_STEP (tuning, shown on screen)
 *   B                 STOP - flywheel fastest stop and intake off,
 *                     overrides everything
 *   Y (hold)          MAX SPEED TEST: full power, shows the real top speed.
 *                     Testing only, with nothing loaded. Release to go back.
 *   right trigger     HOLD to run the INTAKE in (captures a ball and carries
 *                     it to the flywheel)
 *   left trigger      HOLD to run the intake BACKWARDS (clear a jam)
 *   dpad left / right AIM servo -/+ AIM_STEP (tuning, shown on screen). The
 *                     servo holds that position for the rest of the match.
 *   A                 not used yet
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
     * target. The screen shows READY. If a feeder is added, it should only
     * fire while this is true.
     */
    static final double READY_TOLERANCE_RPM = 100;

    /**
     * A drop of more than this below the target, after the wheel was READY,
     * counts as a ball going through. Bigger than READY_TOLERANCE_RPM so
     * normal wobble at speed is not mistaken for a shot.
     */
    static final double SHOT_DIP_RPM = 150;

    // --- Stopping ---------------------------------------------------------
    /**
     * Seconds the right-bumper OFF takes to bring the wheel to a stop.
     *
     * ADDED 2026-12-11: with power simply cut, the wheel coasted for a long
     * time. Now OFF keeps speed control on and lowers the target to 0 over
     * this many seconds, so the motor pushes back gently and the wheel
     * follows the target down. Longer if the robot jerks or the wheel slips
     * on its shaft; shorter for quicker stops.
     */
    static final double STOP_RAMP_S = 1.0;
    /**
     * The stop keeps going until the wheel is below STOP_DONE_RPM, however
     * long that takes, up to this backstop. After it the motor brakes instead.
     *
     * Learned 2026-12-11 from the FlywheelDiag log: the hub's speed control
     * takes about 0.6 s to start pushing back, then slows the wheel at about
     * 3000 RPM/s. The first version cut power at exactly STOP_RAMP_S, when
     * the wheel was still at 1971 RPM, and it then coasted for 17 s.
     */
    static final double STOP_TIMEOUT_S = 4.0;
    /** Below this the stop is finished and power is cut completely. */
    static final double STOP_DONE_RPM = 100;
    /**
     * The lowest target the stop ramp asks for. NOT 0, on purpose.
     *
     * Learned 2026-12-11 from the FlywheelDiag log: with a target of exactly
     * 0 the hub stops driving the motor at all (power reads 0) and the wheel
     * coasts. With any target above 0 it pushes back hard. Ending the ramp a
     * little above 0, and below STOP_DONE_RPM, keeps it braking until the
     * stop is finished.
     */
    static final double STOP_FLOOR_RPM = 50;
    /**
     * Below this a hard brake (B) is finished and the motor goes back to
     * FLOAT, so the next normal stop is not a brake.
     */
    static final double STOPPED_RPM = 50;

    // =================== INTAKE ===================
    // Two REV Core Hex motors driving ONE roller, one at each end, on Expansion Hub
    // ports 2 and 3, named "left intake" (port 2) and "right intake" (port 3)
    // in the robot configuration "2026-2027 fly". Power cables only: no encoder is needed to
    // run an intake at a set power.

    /**
     * Which way is "in". BOTH MOTORS DRIVE THE SAME ROLLER, one from each
     * end, facing each other (seen in a photo of the robot, 2026-12-11).
     * Facing each other means the same command turns them opposite ways, so
     * these two settings MUST ALWAYS BE OPPOSITE. If they are the same, the
     * motors fight each other: the roller barely turns and both motors stall
     * at full power.
     *
     * If the roller turns the wrong way (pushes a ball out on the right
     * trigger), swap BOTH settings, never just one.
     *
     * Roller direction NOT YET CHECKED ON THE ROBOT.
     */
    static final DcMotorSimple.Direction INTAKE_LEFT_DIR = DcMotorSimple.Direction.FORWARD;
    static final DcMotorSimple.Direction INTAKE_RIGHT_DIR = DcMotorSimple.Direction.REVERSE;

    /**
     * Power while pulling in.
     *
     * LOWERED from 1.0 to 0.6 on 2026-12-11: at full power the ball just spun
     * against the roller instead of being pulled in. If 0.6 still spins the
     * ball, go lower; if it grabs but is slow, go up in 0.1 steps. If no
     * speed grabs the ball, the roller is probably not pressing on the ball
     * hard enough: check its height, which code cannot fix.
     */
    static final double INTAKE_IN_POWER = 0.6;
    /** Power while running backwards to clear a jam. Gentler on purpose. */
    static final double INTAKE_OUT_POWER = 0.5;
    /** How far a trigger must be pulled to count as held. */
    static final double INTAKE_TRIGGER = 0.3;

    // =================== AIM ===================
    /**
     * Where the aim servo ("angle servo", Expansion Hub servo port 0) is held,
     * 0.0 to 1.0. Set when START is pressed and held there the whole match.
     *
     * SET 2026-12-11 to 0.38: found on the robot with gamepad 2 dpad
     * left/right and confirmed as the right aim. To change it, adjust with
     * the dpad, read "Aim" off the screen, write it here and rebuild.
     *
     * A servo only holds while the program runs. Before START, and with the
     * robot off, it can be pushed by hand.
     */
    static final double AIM_POSITION = 0.38;
    /** How much one dpad press moves the aim. */
    static final double AIM_STEP = 0.02;

    /** Telemetry refresh, fast enough to watch the speed settle. */
    static final int TELEMETRY_MS = 100;

    // =====================================================================

    private DcMotorEx flywheel;
    private DcMotorEx intakeLeft, intakeRight;
    private Servo aim;
    private double aimPosition = AIM_POSITION;
    private String intakeState = "off";
    private VoltageSensor battery;

    private boolean flywheelOn = false;

    // --- Stopping ---
    /** Right bumper OFF: the target is ramping down to 0. */
    private boolean stopping = false;
    /** B: the stop skips the gradual ramp and goes straight to the floor. */
    private boolean stopFast = false;
    /** Backstop only: a stop ran past STOP_TIMEOUT_S, so the motor brakes. */
    private boolean braking = false;
    private double stopFromRpm = 0;
    private final ElapsedTime stopTimer = new ElapsedTime();
    private final ElapsedTime diagTimer = new ElapsedTime();
    private DcMotor.ZeroPowerBehavior zeroPower = DcMotor.ZeroPowerBehavior.FLOAT;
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
        // FLOAT normally: a 6000 RPM wheel stopped hard throws its energy back
        // into the motor and the mounting. Normal stops slow it down under
        // speed control instead (see STOP_RAMP_S). Only B switches to BRAKE.
        flywheel.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.FLOAT);

        intakeLeft = hardwareMap.get(DcMotorEx.class, "left intake");
        intakeRight = hardwareMap.get(DcMotorEx.class, "right intake");
        intakeLeft.setDirection(INTAKE_LEFT_DIR);
        intakeRight.setDirection(INTAKE_RIGHT_DIR);
        for (DcMotorEx m : new DcMotorEx[]{intakeLeft, intakeRight}) {
            m.setMode(DcMotor.RunMode.RUN_WITHOUT_ENCODER);
            // BRAKE so a half-captured ball is held, not dropped.
            m.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.BRAKE);
        }

        // Looked up now, but NOT moved until START: nothing on the robot
        // should move during INIT.
        aim = hardwareMap.get(Servo.class, "angle servo");

        battery = hardwareMap.voltageSensor.iterator().next();

        // One bulk read per loop instead of a separate call per sensor.
        for (LynxModule hub : hardwareMap.getAll(LynxModule.class)) {
            hub.setBulkCachingMode(LynxModule.BulkCachingMode.AUTO);
        }

        telemetry.setMsTransmissionInterval(TELEMETRY_MS);
        telemetry.addLine("Ready. Keep hands clear of the flywheel.");
        telemetry.addData("Battery", "%.2f V", battery.getVoltage());
        telemetry.addLine("GP2 right bumper = flywheel on/off, B = stop");
        telemetry.addLine("GP2 right trigger = intake in, left trigger = out");
        telemetry.update();

        waitForStart();

        // Lock the aim. From here the servo holds this position.
        aim.setPosition(aimPosition);

        // Previous-frame button states, for rising-edge detection.
        boolean pRB = false, pUp = false, pDown = false;
        boolean pAimL = false, pAimR = false;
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
                boolean wasOnThisLoop = flywheelOn;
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

                double actualRpm = ticksPerSecToRpm(flywheel.getVelocity());

                // How to stop. B brakes hard. Turning off with the right
                // bumper, or letting go of Y while the flywheel is off,
                // slows the wheel down smoothly instead of cutting power.
                // B: the same speed-controlled stop, but the target drops
                // straight to STOP_FLOOR_RPM with no gradual ramp. Measured
                // 2026-12-11: the motor's own BRAKE took 5.5 s from 3000 RPM,
                // while speed control slows the wheel at about 3000 RPM/s.
                if (gamepad2.b) {
                    if (!(stopping && stopFast) && !braking
                            && Math.abs(actualRpm) >= STOP_DONE_RPM) {
                        stopping = true;
                        stopFast = true;
                        stopFromRpm = Math.max(0, actualRpm);
                        stopTimer.reset();
                    }
                } else if ((wasOnThisLoop && !flywheelOn)
                        || (wasMaxTest && !maxTest && !flywheelOn)) {
                    stopping = true;
                    stopFast = false;
                    stopFromRpm = Math.max(0, actualRpm);
                    stopTimer.reset();
                }
                if (flywheelOn || maxTest) {
                    // Turned back on part way through a stop: carry on from
                    // wherever the wheel is.
                    stopping = false;
                    braking = false;
                }

                if (maxTest) {
                    setZeroPower(DcMotor.ZeroPowerBehavior.FLOAT);
                    flywheel.setPower(1.0);
                } else if (flywheelOn) {
                    setZeroPower(DcMotor.ZeroPowerBehavior.FLOAT);
                    flywheel.setVelocity(rpmToTicksPerSec(targetRpm));
                } else if (braking) {
                    setZeroPower(DcMotor.ZeroPowerBehavior.BRAKE);
                    flywheel.setPower(0);
                    if (Math.abs(actualRpm) < STOPPED_RPM) {
                        braking = false;
                        setZeroPower(DcMotor.ZeroPowerBehavior.FLOAT);
                    }
                } else if (stopping) {
                    // The target falls in a straight line from the speed the
                    // wheel had to 0 over STOP_RAMP_S. The wheel is always a
                    // little faster than the target, so the speed control
                    // pushes back gently and the wheel follows it down.
                    // After STOP_RAMP_S the target stays at STOP_FLOOR_RPM and
                    // the speed control keeps pulling the wheel down until it
                    // is actually stopped.
                    double t = stopTimer.seconds();
                    double rampRpm = stopFast
                            ? STOP_FLOOR_RPM
                            : stopFromRpm * (1.0 - t / STOP_RAMP_S);
                    if (actualRpm < STOP_DONE_RPM) {
                        stopping = false;
                        flywheel.setPower(0);
                    } else if (t >= STOP_TIMEOUT_S) {
                        // Backstop: still turning, so brake the rest.
                        stopping = false;
                        braking = true;
                        setZeroPower(DcMotor.ZeroPowerBehavior.BRAKE);
                        flywheel.setPower(0);
                    } else {
                        flywheel.setVelocity(rpmToTicksPerSec(Math.max(STOP_FLOOR_RPM, rampRpm)));
                    }
                } else {
                    setZeroPower(DcMotor.ZeroPowerBehavior.FLOAT);
                    flywheel.setPower(0);
                }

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

                // ---------- AIM (gamepad 2 dpad left / right) ----------
                // One step per press. The servo holds wherever it is left.
                if (gamepad2.dpad_right && !pAimR) {
                    aimPosition = Math.min(1.0, aimPosition + AIM_STEP);
                    aim.setPosition(aimPosition);
                }
                if (gamepad2.dpad_left && !pAimL) {
                    aimPosition = Math.max(0.0, aimPosition - AIM_STEP);
                    aim.setPosition(aimPosition);
                }
                pAimR = gamepad2.dpad_right;
                pAimL = gamepad2.dpad_left;

                // ---------- INTAKE (gamepad 2 triggers) ----------
                // Hold-to-run: letting go always stops it. B wins over both
                // triggers. If both triggers are held, in wins.
                double intakePower;
                if (gamepad2.b) {
                    intakePower = 0;
                    intakeState = "off (B)";
                } else if (gamepad2.right_trigger > INTAKE_TRIGGER) {
                    intakePower = INTAKE_IN_POWER;
                    intakeState = "IN";
                } else if (gamepad2.left_trigger > INTAKE_TRIGGER) {
                    intakePower = -INTAKE_OUT_POWER;
                    intakeState = "OUT (clearing)";
                } else {
                    intakePower = 0;
                    intakeState = "off";
                }
                intakeLeft.setPower(intakePower);
                intakeRight.setPower(intakePower);

                // Diagnostic log for the stop behaviour, read with
                // adb logcat -s FlywheelDiag. 10 times a second while the
                // wheel is moving or anything is happening.
                if (diagTimer.milliseconds() >= 100
                        && (Math.abs(actualRpm) > 20 || flywheelOn || maxTest)) {
                    diagTimer.reset();
                    RobotLog.dd("FlywheelDiag",
                            "on=%b stop=%b fast=%b brake=%b max=%b target=%.0f rpm=%.0f power=%.2f v=%.2f zp=%s",
                            flywheelOn, stopping, stopFast, braking, maxTest, targetRpm, actualRpm,
                            flywheel.getPower(), battery.getVoltage(), zeroPower);
                }

                showTelemetry(drive, speed, actualRpm, ready);
            }
        } finally {
            // R10 / G403 / G404: nothing may be powered once the op mode ends,
            // including when it ends because of an exception or a stop press.
            drive.stop();
            flywheel.setPower(0);
            intakeLeft.setPower(0);
            intakeRight.setPower(0);
        }
    }

    private void showTelemetry(MecanumDrive drive, double speed,
                               double actualRpm, boolean ready) {
        String status;
        if (maxTest) {
            status = "*** MAX SPEED TEST (full power) ***";
        } else if (braking) {
            status = "BRAKING";
        } else if (stopping) {
            status = stopFast ? "STOPPING FAST (B)" : "STOPPING...";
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
        telemetry.addData("Intake", "%s  (RT in, LT out)", intakeState);
        telemetry.addData("Aim", "%.2f  (dpad L/R, code has %.2f)", aimPosition, AIM_POSITION);
        telemetry.addData("Battery", "%.2f V", battery.getVoltage());
        telemetry.addData("Drive", "%s (%.2f), %s",
                speed < DRIVE_FULL ? "SLOW" : "normal", speed,
                drive.isFieldCentric() ? "field-centric" : "robot-centric");
        telemetry.addData("Heading", "%.0f deg (GP1 start to re-zero)", drive.getHeadingDeg());
        telemetry.update();
    }

    /** Change the motor's zero-power behaviour only when it actually changes. */
    private void setZeroPower(DcMotor.ZeroPowerBehavior z) {
        if (z != zeroPower) {
            flywheel.setZeroPowerBehavior(z);
            zeroPower = z;
        }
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
