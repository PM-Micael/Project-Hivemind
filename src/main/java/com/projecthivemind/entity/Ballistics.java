package com.projecthivemind.entity;

import net.minecraft.world.phys.Vec3;

/**
 * Where to point a bow to hit something that moves. An arrow leaves at a speed, loses a little of it every tick and falls; the target moves
 * meanwhile. {@link #aim} finds the direction by first working out where the target will be when the arrow gets there, then how high to
 * aim for the arrow's fall, and repeating both a few times (each answer moves the other a little).
 */
public final class Ballistics {
    /** What an arrow does each tick in the game: moves, loses 1% of its speed, then falls by this much. */
    private static final double DRAG = 0.99D;
    private static final double GRAVITY = 0.05D;
    private static final int MAX_FLIGHT_TICKS = 120;
    private static final int LEAD_PASSES = 3;
    private static final int ARC_PASSES = 5;

    private Ballistics() {
    }

    /** The direction (not normalised) to shoot from {@code from} at this speed, to hit {@code target} moving at {@code velocity} (blocks per tick). */
    public static Vec3 aim(Vec3 from, Vec3 target, Vec3 velocity, double speed) {
        Vec3 point = target;
        for (int pass = 0; pass < LEAD_PASSES; pass++) {
            point = target.add(velocity.scale(arc(point.subtract(from), speed)[1]));
        }
        double[] arc = arc(point.subtract(from), speed);
        return new Vec3(point.x - from.x, arc[0], point.z - from.z);
    }

    /**
     * For a target {@code delta} away, the height to aim at so that the falling arrow passes through it, and how many ticks it takes to get
     * there: {y, ticks}.
     */
    private static double[] arc(Vec3 delta, double speed) {
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        if (horizontal < 1.0E-3D) {
            return new double[] {delta.y, 1.0D};
        }
        double aimY = delta.y;
        double ticks = horizontal / speed;
        for (int pass = 0; pass < ARC_PASSES; pass++) {
            Vec3 launch = new Vec3(delta.x, aimY, delta.z).normalize().scale(speed);
            double x = 0.0D;
            double y = 0.0D;
            double vx = Math.sqrt(launch.x * launch.x + launch.z * launch.z);
            double vy = launch.y;
            double tick = 0.0D;
            double reachedY = delta.y;
            for (int i = 0; i < MAX_FLIGHT_TICKS; i++) {
                double nextX = x + vx;
                double nextY = y + vy;
                if (nextX >= horizontal) {
                    // Partway through this tick: where the arrow crosses the target's distance.
                    double part = vx <= 0.0D ? 0.0D : (horizontal - x) / vx;
                    reachedY = y + vy * part;
                    tick = i + part;
                    break;
                }
                x = nextX;
                y = nextY;
                vx *= DRAG;
                vy = vy * DRAG - GRAVITY;
                reachedY = y;
                tick = i + 1;
            }
            ticks = tick;
            aimY += delta.y - reachedY;
        }
        return new double[] {aimY, ticks};
    }

    /** Watches one target over the last few ticks, to know how fast it is going. */
    public static final class Tracker {
        private static final int SAMPLES = 6;
        /** A target not seen for this long is a new one. */
        private static final int MAX_GAP = 5;

        private final Vec3[] points = new Vec3[SAMPLES];
        private final int[] times = new int[SAMPLES];
        private int count;
        private int next;
        private int targetId = -1;

        /** Note where the target is at this tick. */
        public void track(int id, Vec3 point, int time) {
            if (id != targetId || (count > 0 && time - times[(next + SAMPLES - 1) % SAMPLES] > MAX_GAP)) {
                targetId = id;
                count = 0;
            }
            points[next] = point;
            times[next] = time;
            next = (next + 1) % SAMPLES;
            count = Math.min(SAMPLES, count + 1);
        }

        /** Blocks per tick, over the samples held (zero until there are two). */
        public Vec3 velocity() {
            if (count < 2) {
                return Vec3.ZERO;
            }
            int newest = (next + SAMPLES - 1) % SAMPLES;
            int oldest = (next + SAMPLES - count) % SAMPLES;
            int span = times[newest] - times[oldest];
            return span <= 0 ? Vec3.ZERO : points[newest].subtract(points[oldest]).scale(1.0D / span);
        }
    }
}
