package com.myriad.client.firstperson.ranged;

/**
 * Pure camera-space kinematics for Qinuo's Orbit variable rifle and Sky Armor arms.
 * Right-handed authoring (+X right, +Y up, -Z forward); left main hand applies exact
 * sagittal mirroring at the output layer. Stateless and idempotent for any sample time.
 */
public final class OrbitRifleKinematics {
    public static final double INSPECT_TICKS = 80.0;
    public static final double SWAP_TICKS = 7.0;
    public static final double DISENGAGE_TICKS = 8.0;

    private OrbitRifleKinematics() {}

    public record RiflePose(
            double x, double y, double z,
            double pitch, double yaw, double roll,
            double scale,
            double magX, double magY, double magZ,
            double magPitch, double magRoll, double magScale,
            int displayForm,
            double droneAlpha,
            double leftDroneX, double leftDroneY, double leftDroneZ, double leftDroneYaw, double leftDronePitch, double leftDroneRoll,
            double rightDroneX, double rightDroneY, double rightDroneZ, double rightDroneYaw, double rightDronePitch, double rightDroneRoll) {

        public RiflePose mirror() {
            return new RiflePose(
                    -x, y, z,
                    pitch, -yaw, -roll,
                    scale,
                    -magX, magY, magZ,
                    magPitch, -magRoll, magScale,
                    displayForm,
                    droneAlpha,
                    -rightDroneX, rightDroneY, rightDroneZ, -rightDroneYaw, rightDronePitch, -rightDroneRoll,
                    -leftDroneX, leftDroneY, leftDroneZ, -leftDroneYaw, leftDronePitch, -leftDroneRoll);
        }
    }

    public record ArmorArmPose(
            double x, double y, double z,
            double pitch, double yaw, double roll,
            double armScale,
            double podX, double podY, double podZ, double podScale,
            double barrelZ, double barrelScale,
            boolean bladeVisible,
            double bladeX, double bladeY, double bladeZ,
            double bladePitch, double bladeYaw, double bladeRoll, double bladeScale) {}

    public record ArmorPair(ArmorArmPose left, ArmorArmPose right) {}

    public record RifleInput(
            int gun,
            boolean leftHand,
            boolean reduced,
            double sprintBlend,
            double walkPos,
            double walkSpeed,
            double equipProgress,
            double shotAge,
            int shotGun,
            int shotParity,
            double swapAge,
            double reloadProgress,
            boolean reloading,
            double perfectPulseAge,
            double commandAge,
            boolean commandIsFormation,
            double dashAge,
            double dashSide,
            double inspectProgress,
            double assemblyLock,
            double disengageProgress) {}

    public record ArmorInput(
            boolean reduced,
            double lock,
            double clock,
            double sprintBlend,
            double leftShotAge,
            double rightShotAge,
            double qChargeProgress,
            double qFireAge,
            double wFirstProgress,
            double wSecondProgress,
            double dashAge,
            double rChargeProgress,
            double rFireAge,
            double disengageProgress) {}

    public static double smooth(double x) {
        double c = Math.clamp(x, 0.0, 1.0);
        return c * c * (3.0 - 2.0 * c);
    }

    public static double smoother(double x) {
        double c = Math.clamp(x, 0.0, 1.0);
        return c * c * c * (c * (c * 6.0 - 15.0) + 10.0);
    }

    public static double pulse(double age, double rise, double fall) {
        if (!Double.isFinite(age) || age < 0.0) return 0.0;
        double up = smooth(age / Math.max(1e-4, rise));
        double down = Math.exp(-Math.max(0.0, age - rise * 0.45) / Math.max(1e-4, fall));
        return up * down;
    }

    public static double dampedWave(double age, double decay, double freq) {
        if (!Double.isFinite(age) || age < 0.0 || age > 20.0) return 0.0;
        return Math.exp(-decay * age) * Math.sin(freq * age);
    }

    public static RiflePose sampleRifle(RifleInput in) {
        int gun = Math.clamp(in.gun(), 0, 3);
        double motion = in.reduced() ? 0.30 : 1.0;

        // Differentiated baseline holds per rifle variant (all keep generous crosshair clearance).
        double baseX, baseY, baseZ, basePitch, baseYaw, baseRoll, baseScale;
        switch (gun) {
            case 1 -> { // Pierce: forward-settled marksman profile
                baseX = 0.388; baseY = -0.356; baseZ = -0.835;
                basePitch = 0.055; baseYaw = 0.130; baseRoll = -0.035; baseScale = 0.77;
            }
            case 2 -> { // Suppress: wider low-slung heavy burst grip
                baseX = 0.408; baseY = -0.376; baseZ = -0.805;
                basePitch = 0.045; baseYaw = 0.158; baseRoll = -0.068; baseScale = 0.78;
            }
            case 3 -> { // Rail: weighty back-seated sniper balance
                baseX = 0.398; baseY = -0.368; baseZ = -0.858;
                basePitch = 0.072; baseYaw = 0.122; baseRoll = -0.025; baseScale = 0.78;
            }
            default -> { // Rapid: agile compact tactical rifle
                baseX = 0.395; baseY = -0.364; baseZ = -0.812;
                basePitch = 0.062; baseYaw = 0.145; baseRoll = -0.048; baseScale = 0.77;
            }
        }

        double x = baseX, y = baseY, z = baseZ;
        double pitch = basePitch, yaw = baseYaw, roll = baseRoll;

        // Tactical low-ready sprint carry (suppressed during shooting, reload, inspect, or armor).
        double combatSuppress = (in.reloading() || in.inspectProgress() > 0.0 || in.shotAge() < 4.5) ? 0.0 : 1.0;
        double sp = smoother(in.sprintBlend()) * combatSuppress;
        if (sp > 1e-4) {
            double strideX = Math.sin(in.walkPos()) * in.walkSpeed() * motion;
            double strideY = Math.abs(Math.cos(in.walkPos())) * in.walkSpeed() * motion;
            x += (-0.118 + 0.018 * strideX) * sp;
            y += (-0.095 - 0.016 * strideY) * sp;
            z += (-0.024 + 0.010 * strideY) * sp;
            yaw += (0.44 + 0.04 * strideX) * sp;
            pitch += (-0.21 - 0.03 * strideY) * sp;
            roll += (0.24 - 0.05 * strideX) * sp;
        }

        // Form-swap mechanical rail snap micro-settle.
        if (Double.isFinite(in.swapAge()) && in.swapAge() >= 0.0 && in.swapAge() < SWAP_TICKS) {
            double s = in.swapAge() / SWAP_TICKS;
            double dip = Math.sin(s * Math.PI) * Math.exp(-2.1 * s) * motion;
            double lockSnap = dampedWave(Math.max(0.0, in.swapAge() - 2.4), 0.75, 2.3) * motion;
            y -= 0.048 * dip;
            z += 0.032 * dip;
            pitch -= 0.075 * dip - 0.055 * lockSnap;
            roll -= 0.13 * dip - 0.07 * lockSnap;
        }

        // Underdamped spring recoil tailored per rifle weight.
        if (Double.isFinite(in.shotAge()) && in.shotAge() >= 0.0 && in.shotAge() < 12.0) {
            int sg = Math.clamp(in.shotGun(), 0, 3);
            double weight = switch (sg) {
                case 1 -> 1.05;
                case 2 -> 0.68;
                case 3 -> 1.62;
                default -> 0.76;
            };
            double backDecay = sg == 3 ? 2.4 : 1.45;
            double kick = pulse(in.shotAge(), 0.35, backDecay) * weight * motion;
            double ring = dampedWave(in.shotAge(), sg == 3 ? 0.55 : 0.85, sg == 3 ? 1.85 : 2.55) * weight * motion;
            double parity = (in.shotParity() & 1) == 0 ? 1.0 : -1.0;
            z += 0.068 * kick;
            y += 0.013 * kick - 0.008 * ring;
            x += 0.007 * parity * ring;
            pitch += 0.092 * kick - 0.028 * ring;
            roll += (0.042 * parity * kick + 0.028 * parity * ring);
            yaw -= 0.018 * parity * kick;
        }

        // Four-stage rhythmic reload kept cleanly in lower-right safety corridor (clear of crosshair).
        double magX = 0.0, magY = -0.140, magZ = -0.112;
        double magPitch = -0.122, magRoll = 0.0, magScale = baseScale;
        if (in.reloading() && in.reloadProgress() > 0.0 && in.reloadProgress() < 1.0) {
            double r = in.reloadProgress();
            double env = smooth(r / 0.14) * (1.0 - smooth((r - 0.84) / 0.16));
            // Keep rifle slightly lower and outward-canted so crosshair stays open.
            x += (-0.068) * env;
            y += (-0.036 + 0.055 * smooth((r - 0.10) / 0.20) * (1.0 - smooth((r - 0.76) / 0.20))) * env;
            z += (0.025) * env;
            yaw += 0.26 * env;
            roll += 0.56 * env;
            pitch += 0.11 * env;

            // Magazine drop (0.16..0.52) -> fresh mag insertion (0.54..0.76) -> firm palm slap (0.76..0.88).
            double drop;
            if (r < 0.16) {
                drop = 0.06 * smooth(r / 0.16);
            } else if (r < 0.48) {
                drop = 0.06 + 0.94 * smoother((r - 0.16) / 0.30);
            } else if (r < 0.54) {
                drop = 1.0;
            } else if (r < 0.76) {
                drop = 1.0 - smoother((r - 0.54) / 0.22);
            } else {
                drop = 0.0;
            }
            magX += 0.14 * drop;
            magY -= 0.54 * drop;
            magZ -= 0.06 * drop;
            magRoll += 0.18 * drop;
            if (r >= 0.44 && r <= 0.56) {
                double hide = smooth((r - 0.44) / 0.04) * (1.0 - smooth((r - 0.52) / 0.04));
                magScale = baseScale * Math.max(0.01, 1.0 - hide);
            }

            // Crisp magazine seat slap impulse at r=0.76.
            if (r >= 0.74 && r <= 0.92) {
                double slap = Math.sin(Math.clamp((r - 0.74) / 0.14, 0.0, 1.0) * Math.PI) * motion;
                y += 0.036 * slap;
                pitch += 0.095 * slap;
                roll -= 0.11 * slap;
            }
            // Brief charging-handle rack settle at r=0.84..0.98.
            if (r >= 0.83) {
                double rack = Math.sin(Math.clamp((r - 0.83) / 0.15, 0.0, 1.0) * Math.PI) * motion;
                z += 0.042 * rack;
                roll -= 0.09 * rack;
            }
        }

        // Perfect reload lock-in snap feedback.
        if (Double.isFinite(in.perfectPulseAge()) && in.perfectPulseAge() >= 0.0 && in.perfectPulseAge() < 7.0) {
            double snap = pulse(in.perfectPulseAge(), 0.5, 1.8) * motion;
            y += 0.042 * snap;
            z -= 0.022 * snap;
            pitch += 0.11 * snap;
            roll -= 0.12 * snap;
        }

        // Q Authorization / W Formation tactical wrist-order micro-tuck.
        if (Double.isFinite(in.commandAge()) && in.commandAge() >= 0.0 && in.commandAge() < 8.0) {
            double c = pulse(in.commandAge(), 1.2, 2.2) * motion;
            double dir = in.commandIsFormation() ? 1.0 : -0.8;
            x += 0.048 * c;
            y -= 0.042 * c;
            z += 0.028 * c;
            pitch -= 0.105 * c;
            yaw -= 0.12 * c * dir;
            roll -= 0.19 * c;
        }

        // E1 Pulse Boost dash inertia tuck & bank.
        if (Double.isFinite(in.dashAge()) && in.dashAge() >= 0.0 && in.dashAge() < 9.0) {
            double d = pulse(in.dashAge(), 0.9, 2.8) * motion;
            x += (0.04 + 0.055 * in.dashSide()) * d;
            y -= 0.068 * d;
            z += 0.095 * d;
            pitch -= 0.13 * d;
            roll += (-0.18 + 0.16 * in.dashSide()) * d;
        }

        // Armor assembly lowering or post-armor smooth draw recovery.
        if (in.assemblyLock() > 0.0) {
            double lower = smooth(in.assemblyLock() / 0.44);
            x += 0.24 * lower;
            y -= 0.88 * lower;
            z += 0.18 * lower;
            pitch -= 0.45 * lower;
            roll -= 0.35 * lower;
        } else if (in.disengageProgress() > 0.0 && in.disengageProgress() < 1.0) {
            double lift = 1.0 - smoother(in.disengageProgress());
            x += 0.18 * lift;
            y -= 0.62 * lift;
            z += 0.14 * lift;
            pitch -= 0.36 * lift;
            roll -= 0.28 * lift;
        }

        // Subtle vanilla equip lowering only during idle non-action draw.
        if (in.equipProgress() > 0.0 && in.assemblyLock() <= 0.0 && in.inspectProgress() <= 0.0) {
            y -= 0.32 * in.equipProgress();
        }

        // Four-beat narrative weapon inspection kept BELOW center crosshair (even with Rail scope).
        int displayForm = gun;
        double droneAlpha = 0.0;
        double ldx = -1.10, ldy = 0.38, ldz = -1.52, ldyaw = Math.PI + 0.24, ldpitch = -0.24, ldroll = 0.0;
        double rdx = 1.10, rdy = 0.38, rdz = -1.52, rdyaw = Math.PI - 0.24, rdpitch = -0.24, rdroll = 0.0;
        if (in.inspectProgress() > 0.0 && in.inspectProgress() < 1.0) {
            double t = in.inspectProgress();
            double enter = smoother(t / 0.16);
            double exit = 1.0 - smoother((t - 0.82) / 0.18);
            double hold = enter * exit;

            // Keep rifle & tall Rail optic clearly below center reticle.
            double targetX = 0.145;
            double targetY = -0.295 + 0.020 * Math.sin(t * Math.PI * 2.0) * motion;
            double targetZ = -0.985;
            double sideTilt = Math.sin(Math.clamp((t - 0.36) / 0.44, 0.0, 1.0) * Math.PI);
            double targetYaw = 1.08 + 0.16 * sideTilt;
            double targetRoll = 0.20 - 0.34 * sideTilt;
            double targetPitch = 0.03 + 0.06 * Math.sin(t * Math.PI);

            x = lerp(x, targetX, hold);
            y = lerp(y, targetY, hold);
            z = lerp(z, targetZ, hold);
            yaw = lerp(yaw, targetYaw, hold);
            roll = lerp(roll, targetRoll, hold);
            pitch = lerp(pitch, targetPitch, hold);

            // Beat 2 (0.16..0.38): crisp magazine half-draw check & firm re-seat click.
            if (t >= 0.16 && t <= 0.39) {
                double check = Math.sin(Math.clamp((t - 0.16) / 0.20, 0.0, 1.0) * Math.PI);
                magY -= 0.19 * check;
                magX += 0.045 * check;
                if (t >= 0.34) {
                    double click = Math.sin(Math.clamp((t - 0.34) / 0.05, 0.0, 1.0) * Math.PI) * motion;
                    y += 0.022 * click;
                    pitch += 0.05 * click;
                }
            }

            // Beat 3 (0.38..0.78): calm sequential 4-form calibration + Falcon/Chongming escort formation swoop.
            if (t >= 0.38 && t <= 0.80) {
                double phase = Math.clamp((t - 0.38) / 0.40, 0.0, 0.9999);
                int step = (int) (phase * 4.0);
                double stepFrac = phase * 4.0 - step;
                displayForm = (gun + step) % 4;
                if (step > 0 && stepFrac < 0.24) {
                    double cal = Math.sin((stepFrac / 0.24) * Math.PI) * motion;
                    z += 0.024 * cal;
                    roll -= 0.075 * cal;
                    pitch += 0.045 * cal;
                }
            }

            // Drones glide into upper-left and upper-right frame flanking the crosshair cleanly.
            if (t >= 0.30 && t <= 0.88) {
                double dIn = smoother((t - 0.30) / 0.16);
                double dOut = 1.0 - smoother((t - 0.72) / 0.16);
                droneAlpha = dIn * dOut;
                double hover = Math.sin(t * Math.PI * 6.0) * 0.026 * motion;
                double bank = (1.0 - droneAlpha) * 0.42;
                ldx = -1.16 + 0.56 * droneAlpha;
                ldy = 0.34 + 0.07 * droneAlpha + hover;
                ldz = -1.52 + 0.06 * droneAlpha;
                ldyaw = Math.PI + (0.26 + 0.10 * droneAlpha);
                ldpitch = -0.22 + 0.06 * hover;
                ldroll = -bank + 0.08 * Math.sin(t * Math.PI * 4.0);

                rdx = 1.16 - 0.56 * droneAlpha;
                rdy = 0.34 + 0.07 * droneAlpha - hover;
                rdz = -1.52 + 0.06 * droneAlpha;
                rdyaw = Math.PI - (0.26 + 0.10 * droneAlpha);
                rdpitch = -0.22 - 0.06 * hover;
                rdroll = bank - 0.08 * Math.sin(t * Math.PI * 4.0);
            }
        }

        // Clamp near-clip safety so model never clips the camera plane.
        z = Math.min(z, -0.45);

        RiflePose pose = new RiflePose(
                x, y, z, pitch, yaw, roll, baseScale,
                magX, magY, magZ, magPitch, magRoll, magScale,
                displayForm,
                droneAlpha,
                ldx, ldy, ldz, ldyaw, ldpitch, ldroll,
                rdx, rdy, rdz, rdyaw, rdpitch, rdroll);
        return in.leftHand() ? pose.mirror() : pose;
    }

    public static ArmorPair sampleArmor(ArmorInput in) {
        double motion = in.reduced() ? 0.30 : 1.0;
        double lock = Math.clamp(in.lock(), 0.0, 1.0);
        // Smooth exit fade when disengaging Sky Armor.
        if (in.disengageProgress() > 0.0 && in.disengageProgress() < 1.0) {
            lock = 1.0 - smoother(in.disengageProgress());
        }
        double close = smooth((lock - 0.15) / 0.47);
        double rack = smooth((lock - 0.32) / 0.42);
        double barrel = smooth((lock - 0.56) / 0.36);
        double lockSnap = (lock > 0.58 && lock < 0.96)
                ? Math.sin(Math.clamp((lock - 0.58) / 0.38, 0.0, 1.0) * Math.PI) * 0.032 * motion
                : 0.0;

        ArmorArmPose left = sampleArmorSide(-1, in, close, rack, barrel, lockSnap, motion);
        ArmorArmPose right = sampleArmorSide(1, in, close, rack, barrel, lockSnap, motion);
        return new ArmorPair(left, right);
    }

    private static ArmorArmPose sampleArmorSide(int sign, ArmorInput in, double close, double rack,
                                                double barrel, double lockSnap, double motion) {
        double gap = in.reduced() ? 0.0 : (1.0 - close);
        double breath = Math.sin(in.clock() * 0.13 + (sign > 0 ? 0.0 : 0.4)) * 0.012 * motion;
        double sp = smoother(in.sprintBlend());

        // Open, commanding cockpit-style framing: arms sit lower & wider so central combat space is unobstructed.
        double x = sign * (0.735 + 0.46 * gap + 0.055 * sp);
        double y = -0.545 - 0.38 * gap + breath - 0.038 * sp + lockSnap;
        double z = -0.955 + 0.08 * gap + 0.05 * sp;
        double roll = sign * (0.56 * gap + 0.08 + 0.10 * sp);
        double yaw = sign * (0.205 - 0.04 * sp);
        double pitch = 0.095 - 0.12 * sp;

        double podX = sign * ((1.0 - rack) * 0.24 + 0.03);
        double podY = 0.085;
        double podZ = -0.20;
        double barrelZ = -0.20 - 0.30 * barrel;

        // Alternating dual-cannon recoil (left and right fire independently with crisp damped bounce).
        double myShotAge = sign < 0 ? in.leftShotAge() : in.rightShotAge();
        double otherShotAge = sign < 0 ? in.rightShotAge() : in.leftShotAge();
        if (Double.isFinite(myShotAge) && myShotAge >= 0.0 && myShotAge < 8.0) {
            double kick = pulse(myShotAge, 0.35, 1.45) * motion;
            double ring = dampedWave(myShotAge, 0.9, 2.4) * motion;
            z += 0.095 * kick;
            barrelZ += 0.075 * kick;
            pitch += 0.095 * kick - 0.025 * ring;
            y += 0.018 * kick;
            roll += sign * 0.05 * kick;
        }
        if (Double.isFinite(otherShotAge) && otherShotAge >= 0.0 && otherShotAge < 6.0) {
            double sym = pulse(otherShotAge, 0.5, 1.4) * 0.22 * motion;
            z += 0.022 * sym;
            pitch += 0.025 * sym;
        }

        // Armor Q (Starlight Beam): inward convergence charge -> strong recoil flare on fire.
        if (in.qChargeProgress() > 0.0) {
            double q = smoother(in.qChargeProgress());
            double vib = Math.sin(in.clock() * 2.4 + sign) * 0.008 * q * motion;
            x -= sign * 0.135 * q;
            y += 0.055 * q + vib;
            z += 0.085 * q;
            yaw += sign * 0.18 * q;
            pitch += 0.08 * q;
            roll -= sign * 0.12 * q;
            podX += sign * 0.04 * q;
        }
        if (Double.isFinite(in.qFireAge()) && in.qFireAge() >= 0.0 && in.qFireAge() < 10.0) {
            double qf = pulse(in.qFireAge(), 0.45, 2.4) * motion;
            x += sign * 0.08 * qf;
            y += 0.045 * qf;
            z += 0.165 * qf;
            pitch += 0.18 * qf;
            roll += sign * 0.16 * qf;
            barrelZ += 0.09 * qf;
        }

        // Armor E Dash: sweep both arms back and low.
        if (Double.isFinite(in.dashAge()) && in.dashAge() >= 0.0 && in.dashAge() < 10.0) {
            double d = pulse(in.dashAge(), 0.8, 3.0) * motion;
            x += sign * 0.09 * d;
            y -= 0.075 * d;
            z += 0.125 * d;
            pitch -= 0.16 * d;
            roll += sign * 0.14 * d;
        }

        // Armor R (Final Salvo): grand wide brace + pod flare -> massive dual recoil burst.
        if (in.rChargeProgress() > 0.0) {
            double r = smoother(in.rChargeProgress());
            double vib = Math.sin(in.clock() * 2.8 + sign * 1.5) * 0.011 * r * motion;
            x += sign * 0.11 * r;
            y += 0.065 * r + vib;
            z += 0.115 * r;
            pitch += 0.16 * r;
            yaw -= sign * 0.08 * r;
            roll += sign * 0.18 * r;
            podX += sign * 0.07 * r;
            podY += 0.05 * r;
        }
        if (Double.isFinite(in.rFireAge()) && in.rFireAge() >= 0.0 && in.rFireAge() < 12.0) {
            double rf = pulse(in.rFireAge(), 0.4, 2.9) * motion;
            x += sign * 0.13 * rf;
            y += 0.06 * rf;
            z += 0.21 * rf;
            pitch += 0.24 * rf;
            roll += sign * 0.22 * rf;
            barrelZ += 0.11 * rf;
        }

        // Armor W (Dual Plasma Blades - Two-stage combo):
        // Stage 1 (FIRST): right arm executes diagonal inward cleave while left arm coils wide.
        // Stage 2 (SECOND): both arms flare out then snap into a twin X-cross cleave across lower-mid space!
        boolean bladeVisible = false;
        double bladeX = 0.0, bladeY = 0.08, bladeZ = -0.64;
        double bladePitch = 0.0, bladeYaw = 0.0, bladeRoll = 0.0, bladeScale = 0.0;

        if (in.wSecondProgress() > 0.0 && in.wSecondProgress() < 1.0) {
            double p = in.wSecondProgress();
            bladeVisible = true;
            double wind = smooth(p / 0.22) * (1.0 - smooth((p - 0.22) / 0.20));
            double slash = smooth((p - 0.18) / 0.26) * (1.0 - smooth((p - 0.62) / 0.38));
            double extend = smooth(p / 0.16) * (1.0 - smooth((p - 0.72) / 0.28));

            x += sign * (0.14 * wind - 0.24 * slash);
            y += (0.11 * wind - 0.04 * slash);
            z += (0.09 * wind - 0.18 * slash);
            yaw += sign * (-0.34 * wind + 0.82 * slash);
            pitch += (0.18 * wind - 0.22 * slash);
            roll += sign * (0.38 * wind - 0.54 * slash);

            bladeScale = 1.28 * extend;
            bladeZ = -0.58 - 0.26 * slash;
            bladeYaw = sign * (0.28 * slash - 0.12 * wind);
            bladePitch = -0.14 * slash;
            bladeRoll = sign * (0.45 * slash);
        } else if (in.wFirstProgress() > 0.0 && in.wFirstProgress() < 1.0) {
            double p = in.wFirstProgress();
            bladeVisible = true;
            double wind = smooth(p / 0.22) * (1.0 - smooth((p - 0.22) / 0.18));
            double slash = smooth((p - 0.18) / 0.32) * (1.0 - smooth((p - 0.68) / 0.32));
            double extend = smooth(p / 0.18) * (1.0 - smooth((p - 0.78) / 0.22));

            if (sign > 0) {
                // Right arm leads with sweeping inward cleave.
                x += (0.12 * wind - 0.30 * slash);
                y += (0.09 * wind - 0.05 * slash);
                z += (0.08 * wind - 0.20 * slash);
                yaw += (-0.30 * wind + 0.96 * slash);
                pitch += (0.14 * wind - 0.24 * slash);
                roll += (0.32 * wind - 0.62 * slash);
                bladeScale = 1.32 * extend;
                bladeZ = -0.58 - 0.28 * slash;
                bladeYaw = 0.34 * slash;
                bladeRoll = 0.55 * slash;
            } else {
                // Left arm pulls back to coil for the incoming Stage-2 cross cleave.
                x -= 0.14 * (wind + 0.7 * slash);
                y += 0.08 * (wind + 0.5 * slash);
                z += 0.11 * (wind + 0.6 * slash);
                yaw -= 0.28 * (wind + 0.6 * slash);
                roll -= 0.34 * (wind + 0.6 * slash);
                bladeScale = 0.85 * extend;
                bladeZ = -0.50;
                bladeRoll = -0.25;
            }
        }

        z = Math.min(z, -0.48);

        return new ArmorArmPose(
                x, y, z,
                pitch, yaw, roll,
                0.56 * close,
                podX, podY, podZ, 0.48 * rack,
                barrelZ, 0.52 * barrel,
                bladeVisible && bladeScale > 0.02,
                bladeX, bladeY, bladeZ,
                bladePitch, bladeYaw, bladeRoll, bladeScale);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
