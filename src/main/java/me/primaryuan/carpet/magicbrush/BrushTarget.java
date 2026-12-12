package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;

/** A visible point under the crosshair. Picking never depends on which display entities loaded. */
record BrushTarget(BrushStroke stroke, Vec3 point, double distance, double angularError) {
    // Squared tangent of the angular error; ignore differences below crosshair precision.
    private static final double ANGULAR_ERROR_TOLERANCE = 1e-12;

    static BrushTarget pick(BrushRepository repository, BrushPlayerView player, boolean endpoints) {
        Vec3 eye = player.eye();
        Vec3 ray = player.view().normalize();
        var cell = BrushNeighborhood.Cell.at(player.dimension(), eye);
        boolean preferOwn = !endpoints && !player.canEraseOthers();
        BrushTarget best = null;
        for (BrushStroke stroke : repository.neighborhood().around(cell)) {
            if (stroke.distanceToSqr(eye) > 17 * 17) continue;
            if (endpoints) {
                best = consider(player, eye, ray, stroke, stroke.firstPoint(), preferOwn, best);
                best = consider(player, eye, ray, stroke, stroke.lastPoint(), preferOwn, best);
            } else {
                Vec3 a = stroke.firstPoint();
                for (int i = 1; i < stroke.points().size(); i++) {
                    Vec3 b = stroke.points().get(i);
                    Vec3 segment = b.subtract(a);
                    Vec3 side = segment.subtract(ray.scale(segment.dot(ray)));
                    double t = side.lengthSqr() < 1e-10
                            ? (segment.dot(ray) < 0 ? 1 : 0)
                            : Math.clamp(eye.subtract(a).dot(side) / side.lengthSqr(), 0, 1);
                    best = consider(player, eye, ray, stroke, a.add(segment.scale(t)), preferOwn, best);
                    a = b;
                }
            }
        }
        return best;
    }

    private static BrushTarget consider(BrushPlayerView player, Vec3 eye, Vec3 ray,
                                        BrushStroke stroke, Vec3 point, boolean preferOwn, BrushTarget best) {
        Vec3 delta = point.subtract(eye);
        double along = delta.dot(ray);
        if (along <= 0 || !BrushLimits.depthInLimits(delta.length())) return best;
        double radius = Math.min(0.35, 0.08 + along * 0.008 + stroke.width() * 0.25);
        double offsetSquared = delta.subtract(ray.scale(along)).lengthSqr();
        if (offsetSquared > radius * radius) return best;
        double angle = offsetSquared / (along * along);
        if (best != null) {
            boolean own = preferOwn && stroke.owner().equals(player.uuid());
            boolean bestOwn = preferOwn && best.stroke().owner().equals(player.uuid());
            if (own != bestOwn) {
                if (bestOwn) return best;
            } else {
                double difference = angle - best.angularError;
                if (difference > ANGULAR_ERROR_TOLERANCE
                        || (Math.abs(difference) <= ANGULAR_ERROR_TOLERANCE && along >= best.distance)) {
                    return best;
                }
            }
        }
        var wall = player.probe(eye, point);
        if (wall != null && eye.distanceTo(wall.point()) + 0.001 < delta.length()) return best;
        return new BrushTarget(stroke, point, along, angle);
    }
}
