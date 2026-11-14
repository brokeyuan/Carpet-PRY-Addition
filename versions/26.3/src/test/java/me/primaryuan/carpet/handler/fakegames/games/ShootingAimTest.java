package me.primaryuan.carpet.handler.fakegames.games;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 射击球靶射线与鞘翅环面判定。 */
class ShootingAimTest {

    @Test
    void raySphereReportsNearIntersectionDistance() {
        Vec3 origin = new Vec3(0, 0, 0);
        Vec3 direction = new Vec3(1, 0, 0);
        double distance = ShootingGame.raySphereDistance(origin, direction,
                new Vec3(10, 0, 0), 1.0);
        assertEquals(9.0, distance, 1.0E-6);
    }

    @Test
    void raySphereMissesOutsideRadiusAndBehind() {
        Vec3 origin = new Vec3(0, 0, 0);
        Vec3 direction = new Vec3(1, 0, 0);
        assertEquals(-1.0, ShootingGame.raySphereDistance(origin, direction,
                new Vec3(10, 2, 0), 1.0), 1.0E-6);
        assertEquals(-1.0, ShootingGame.raySphereDistance(origin, direction,
                new Vec3(-10, 0, 0), 1.0), 1.0E-6);
    }

    @Test
    void personalModesUseOwnTargetPoolsAndVersusShares() {
        assertTrue(ShootingGame.personalTargetsFor("training"));
        assertTrue(ShootingGame.personalTargetsFor("speed"));
        assertTrue(ShootingGame.personalTargetsFor("accuracy"));
        assertTrue(!ShootingGame.personalTargetsFor("versus"));
    }

    @Test
    void weaponCooldownsMatchTrialValues() {
        assertEquals(8, ShootingGame.weaponCooldown("pistol"));
        assertEquals(4, ShootingGame.weaponCooldown("rifle"));
        assertEquals(16, ShootingGame.weaponCooldown("particle"));
        assertEquals(4, ShootingGame.weaponCooldown("unknown"));
    }

    @Test
    void radiusMatchesConfiguredDiameterRange() {
        assertEquals(0.5, ShootingGame.radiusFor(1.0), 1.0E-9);
        assertEquals(0.75, ShootingGame.radiusFor(1.5), 1.0E-9);
        assertEquals(1.5, ShootingGame.radiusFor(3.0), 1.0E-9);
        assertEquals(0.5, ShootingGame.radiusFor(0.5), 1.0E-9);
    }

    @Test
    void rayPointsNeverPassTheHitPoint() {
        Vec3 from = new Vec3(0, 0, 0);
        Vec3 to = new Vec3(2, 0, 0);
        List<Vec3> points = ShootingGame.rayPoints(from, to);
        assertTrue(!points.isEmpty());
        assertEquals(to, points.get(points.size() - 1));
        for (Vec3 point : points) {
            assertTrue(point.distanceTo(from) <= 2.0 + 1.0E-9,
                    "ray particle must not pass the wall/hit point");
        }
    }

    @Test
    void ringNeedsForwardPlaneCrossingInsideRadius() {
        Vec3 center = new Vec3(0, 0, 0);
        Vec3 normal = new Vec3(0, 0, 1);
        assertTrue(ElytraGame.crossesRing(new Vec3(0, 0, -5), new Vec3(0, 0, 5),
                center, normal));
        assertTrue(!ElytraGame.crossesRing(new Vec3(0, 0, 5), new Vec3(0, 0, -5),
                center, normal), "reverse direction must not count");
        assertTrue(!ElytraGame.crossesRing(new Vec3(3, 0, -5), new Vec3(3, 0, 5),
                center, normal), "outside ring radius must not count");
    }
}
