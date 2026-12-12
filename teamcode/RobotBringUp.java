package org.firstinspires.ftc.teamcode;

import com.qualcomm.hardware.lynx.LynxModule;
import com.qualcomm.robotcore.eventloop.opmode.LinearOpMode;
import com.qualcomm.robotcore.eventloop.opmode.TeleOp;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.qualcomm.robotcore.hardware.DcMotorSimple;
import com.qualcomm.robotcore.util.ElapsedTime;
import com.qualcomm.robotcore.util.RobotLog;

import org.firstinspires.ftc.robotcore.internal.system.AppUtil;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Bring-up / diagnostic op mode. Shows on the Driver Station as "0 BringUp".
 *
 * This program does NOT try to be the competition op mode. It exists to answer
 * the questions that have to be answered before the real op mode can be
 * trusted, one at a time, with the answers written to a file:
 *
 *   Test 1  WHEELS      Which wheel is which, and which way does each spin?
 *   Test 2  DRIVE       Do the sticks produce the motion the driver expects?
 *   Test 3  IMU         Does the heading increase when the robot turns left?
 *
 * Every test logs to /sdcard/FIRST/matchlogs/bringup-<date>.csv on the hub.
 * Retrieve it afterwards with scripts/pull-logs.sh.
 *
 * ---------------------------------------------------------------------------
 * CONTROLS (gamepad 1 unless noted)
 *
 *   LEFT / RIGHT BUMPER   previous / next test
 *   BACK                  mark the current moment in the log (press when
 *                         something looks wrong, so the row is easy to find)
 *
 *   Test 1 WHEELS: X = front left, Y = front right,
 *                  A = back left,  B = back right
 *                  Each spins ONE wheel forward at 30%. Nothing else moves.
 *
 *   Test 2 DRIVE:  left stick = translate, right stick X = turn
 *                  RIGHT TRIGGER held = full speed (otherwise 30%)
 *
 *   Test 3 IMU:    right stick X = turn in place. Read the heading.
 *                  OPTIONS = zero the heading
 * ---------------------------------------------------------------------------
 */
@TeleOp(name = "0 BringUp", group = "Diagnostic")
public class RobotBringUp extends LinearOpMode {

    // Deliberately tame. This program is for finding out what happens,
    // not for driving fast.
    static final double WHEEL_TEST_POWER = 0.30;
    static final double DRIVE_SLOW       = 0.30;
    static final double DRIVE_FULL       = 1.00;
    static final double LOG_INTERVAL_SEC = 0.05;   // 20 Hz

    private DcMotorEx fl, fr, bl, br;
    private MecanumDrive drive;
    private boolean driveIsFieldCentric = false;

    private FileWriter log;
    private String logPath = "(not open)";
    private final ElapsedTime runTime  = new ElapsedTime();
    private final ElapsedTime logTimer = new ElapsedTime();

    private int test = 1;
    private static final int LAST_TEST = 3;

    private int marks = 0;
    private String lastButtons = "";

    @Override
    public void runOpMode() {

        // ----- Hardware. Named exactly as in config/2026-2027.xml. -----
        // If any of these names is wrong the op mode stops here with a clear
        // message, rather than failing halfway through a test.
        try {
            fl = hardwareMap.get(DcMotorEx.class, "front left");
            fr = hardwareMap.get(DcMotorEx.class, "front right");
            bl = hardwareMap.get(DcMotorEx.class, "back left");
            br = hardwareMap.get(DcMotorEx.class, "back right");
        } catch (IllegalArgumentException e) {
            telemetry.addLine("HARDWARE NAME NOT FOUND");
            telemetry.addLine(e.getMessage());
            telemetry.addLine("");
            telemetry.addLine("Check the active configuration on the Driver");
            telemetry.addLine("Station. Expected: 'front left', 'front right',");
            telemetry.addLine("'back left', 'back right', 'imu'.");
            telemetry.update();
            sleep(15000);
            return;
        }

        for (LynxModule hub : hardwareMap.getAll(LynxModule.class)) {
            hub.setBulkCachingMode(LynxModule.BulkCachingMode.AUTO);
        }

        // Raw motors for test 1: no direction applied, so what we see is the
        // motor's own idea of "forward". That is the whole point of test 1.
        for (DcMotorEx m : new DcMotorEx[]{fl, fr, bl, br}) {
            m.setDirection(DcMotorSimple.Direction.FORWARD);
            m.setMode(DcMotor.RunMode.RUN_WITHOUT_ENCODER);
            m.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.BRAKE);
        }
        openLog();

        telemetry.addLine("BRING-UP  --  put the robot on blocks for test 1");
        telemetry.addLine("");
        telemetry.addData("Log file", logPath);
        telemetry.addLine("Bumpers change test. BACK marks the log.");
        telemetry.addLine("Press START.");
        telemetry.update();

        waitForStart();
        if (isStopRequested()) { closeLog(); return; }

        runTime.reset();
        logTimer.reset();

        boolean lbPrev = false, rbPrev = false, backPrev = false;
        boolean optPrev = false;

        while (opModeIsActive()) {

            // ----- Test selection -----
            // Bumpers are the normal way. Start and the dpad left/right are
            // alternates, because a worn bumper should not be able to strand
            // the whole session in test 1 the way it did on 2026-11-12.
            boolean lb = gamepad1.left_bumper  || gamepad1.dpad_left;
            // START is deliberately NOT a next-test control: on a Logitech F310
            // gamepad1.options IS the START button, and test 3 uses it to zero
            // the heading. One physical button cannot do both.
            boolean rb = gamepad1.right_bumper || gamepad1.dpad_right;

            // Log any press, even one that changes nothing, so the CSV shows
            // whether a control is reaching the robot at all.
            logButtons();

            if (rb && !rbPrev && test < LAST_TEST) {
                allStop(); test++;
                writeRow("TEST_CHANGE", "advanced to test " + test);
            }
            if (lb && !lbPrev && test > 1) {
                allStop(); test--;
                writeRow("TEST_CHANGE", "went back to test " + test);
            }
            rbPrev = rb; lbPrev = lb;

            boolean back = gamepad1.back;
            if (back && !backPrev) {
                marks++;
                writeRow("MARK", "operator marked this moment");
            }
            backPrev = back;

            switch (test) {
                case 1:
                    wheelTest();
                    break;
                case 2:
                    driveTest();
                    break;
                case 3: {
                    boolean opt = gamepad1.options;
                    if (opt && !optPrev) zeroHeading();
                    optPrev = opt;
                    imuTest();
                    break;
                }
                default:
                    break;
            }

            maybeLog();
            showTelemetry();
        }

        allStop();
        closeLog();
    }

    // ===================== Test 1: wheel identity =====================
    // One wheel at a time, at FORWARD direction, 30% power. The operator
    // writes down which physical wheel moved and whether it drove the robot
    // forward or backward. That table becomes the *_DIR constants.
    private void wheelTest() {
        double p = WHEEL_TEST_POWER;
        fl.setPower(gamepad1.x ? p : 0);
        fr.setPower(gamepad1.y ? p : 0);
        bl.setPower(gamepad1.a ? p : 0);
        br.setPower(gamepad1.b ? p : 0);
    }

    // ===================== Test 2: driver feel =====================
    // Uses MecanumDrive, so this tests the real mixing and the real
    // direction constants. If forward goes sideways, the *_DIR table from
    // test 1 is wrong.
    private void driveTest() {
        ensureDrive(false);
        double scale = gamepad1.right_trigger > 0.5 ? DRIVE_FULL : DRIVE_SLOW;
        drive.drive(-gamepad1.left_stick_y,
                     gamepad1.left_stick_x,
                     gamepad1.right_stick_x,
                     scale);
    }

    // ===================== Test 3: IMU =====================
    private void imuTest() {
        ensureDrive(true);
        drive.drive(0, 0, gamepad1.right_stick_x, DRIVE_SLOW);
    }

    private void zeroHeading() {
        ensureDrive(true);
        drive.resetHeading();
        writeRow("IMU_ZERO", "heading zeroed");
    }

    // ===================== Shared =====================

    /**
     * Write a row whenever a gamepad 1 button changes state. Without this a
     * silent run is ambiguous: a button that is pressed but ignored looks
     * exactly like a button that was never pressed.
     */
    private void logButtons() {
        StringBuilder now = new StringBuilder();
        if (gamepad1.a) now.append("A");
        if (gamepad1.b) now.append("B");
        if (gamepad1.x) now.append("X");
        if (gamepad1.y) now.append("Y");
        if (gamepad1.left_bumper) now.append(" LB");
        if (gamepad1.right_bumper) now.append(" RB");
        if (gamepad1.dpad_left) now.append(" DL");
        if (gamepad1.dpad_right) now.append(" DR");
        if (gamepad1.start) now.append(" START");
        if (gamepad1.back) now.append(" BACK");
        String s = now.toString();
        if (!s.equals(lastButtons)) {
            writeRow("BUTTONS", "gamepad1: " + (s.isEmpty() ? "(none)" : s));
            lastButtons = s;
        }
    }


    /**
     * Build MecanumDrive on first use. Constructing it applies MecanumDrive's
     * own direction constants, which test 1 deliberately bypasses -- so it is
     * built only once a test actually needs it. Field-centric needs the IMU,
     * so if the mode asked for differs from what we built, rebuild it.
     */
    private void ensureDrive(boolean fieldCentric) {
        if (drive != null && driveIsFieldCentric == fieldCentric) return;
        if (drive != null) drive.stop();
        drive = new MecanumDrive(hardwareMap, fieldCentric);
        driveIsFieldCentric = fieldCentric;
    }

    private void allStop() {
        if (drive != null) drive.stop();
        for (DcMotorEx m : new DcMotorEx[]{fl, fr, bl, br}) m.setPower(0);
    }

    private void showTelemetry() {
        telemetry.addData("TEST", "%d of %d   %s", test, LAST_TEST, testName());
        telemetry.addLine("NEXT TEST: right bumper, or dpad RIGHT");
        telemetry.addLine("PREV TEST: left bumper, or dpad LEFT");
        telemetry.addLine("BACK = mark the log");
        telemetry.addLine("");

        switch (test) {
            case 1:
                telemetry.addLine("One wheel at a time, 30%, no direction applied.");
                telemetry.addLine("X=front left  Y=front right  A=back left  B=back right");
                telemetry.addLine("Write down: which wheel moved, and did it push");
                telemetry.addLine("the robot FORWARD or BACKWARD?");
                telemetry.addData("fl / fr", "%.2f / %.2f", fl.getPower(), fr.getPower());
                telemetry.addData("bl / br", "%.2f / %.2f", bl.getPower(), br.getPower());
                break;
            case 2:
                telemetry.addLine("Left stick translates, right stick X turns.");
                telemetry.addLine("Right trigger = full speed.");
                telemetry.addLine("Check: stick forward -> robot forward?");
                telemetry.addLine("       stick right   -> robot strafes right?");
                telemetry.addData("sticks", "fwd %.2f  strafe %.2f  turn %.2f",
                        -gamepad1.left_stick_y, gamepad1.left_stick_x,
                        gamepad1.right_stick_x);
                break;
            case 3:
                telemetry.addLine("Right stick X turns in place.");
                telemetry.addLine("Press START (the OPTIONS button) to zero.");
                telemetry.addLine("Turning LEFT should make the heading go UP.");
                telemetry.addLine("Check: turning LEFT should make heading go UP.");
                telemetry.addData("Heading (deg)", "%.1f",
                        drive == null ? 0.0 : drive.getHeadingDeg());
                break;
            default: break;
        }

        telemetry.addLine("");
        telemetry.addData("Marks", marks);
        telemetry.addData("Log", logPath);
        telemetry.update();
    }

    private String testName() {
        switch (test) {
            case 1: return "WHEELS";
            case 2: return "DRIVE";
            case 3: return "IMU";
            default: return "?";
        }
    }

    // ===================== Logging =====================
    // One CSV per run, under the folder the Driver Station already uses for
    // match logs, so it survives a rebuild and is easy to pull.
    private void openLog() {
        try {
            File dir = new File(AppUtil.FIRST_FOLDER, "matchlogs");
            if (!dir.exists() && !dir.mkdirs()) {
                logPath = "(could not create matchlogs)";
                return;
            }
            String stamp = new SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US)
                    .format(new Date());
            File f = new File(dir, "bringup-" + stamp + ".csv");
            log = new FileWriter(f);
            log.write("time_s,test,event,note,fl,fr,bl,br,heading_deg\n");
            log.flush();
            logPath = f.getName();
        } catch (IOException e) {
            log = null;
            logPath = "(log failed: " + e.getMessage() + ")";
            RobotLog.ee("BringUp", e, "could not open log");
        }
    }

    private void maybeLog() {
        if (logTimer.seconds() < LOG_INTERVAL_SEC) return;
        logTimer.reset();
        writeRow("SAMPLE", "");
    }

    private void writeRow(String event, String note) {
        if (log == null) return;
        try {
            log.write(String.format(Locale.US,
                    "%.3f,%d,%s,%s,%.2f,%.2f,%.2f,%.2f,%.1f\n",
                    runTime.seconds(), test, event, note.replace(',', ';'),
                    fl.getPower(), fr.getPower(), bl.getPower(), br.getPower(),
                    drive == null ? 0.0 : drive.getHeadingDeg()));
            // Flushed every row: a bring-up run usually ends with the stop
            // button or a battery pull, and an unflushed buffer is a lost run.
            log.flush();
        } catch (IOException e) {
            RobotLog.ee("BringUp", e, "log write failed");
        }
    }

    private void closeLog() {
        if (log == null) return;
        try { log.close(); } catch (IOException ignored) { }
        log = null;
    }
}
