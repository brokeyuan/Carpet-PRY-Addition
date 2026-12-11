package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Spatial index of the columns actually crossed by each saved stroke. */
final class BrushNeighborhood {
    record Cell(String dimension, int x, int z) {
        static Cell at(String dimension, Vec3 p) {
            return new Cell(dimension, (int)Math.floor(p.x / 32), (int)Math.floor(p.z / 32));
        }
    }

    private final Map<Cell, List<BrushStroke>> columns = new HashMap<>();
    private final Map<Cell, List<BrushStroke>> nearby = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Cell, List<BrushStroke>> e) {
            return size() > 128;
        }
    };

    BrushNeighborhood(Map<String, LinkedHashMap<UUID, BrushStroke>> dimensions) {
        for (var entries : dimensions.values()) {
            for (var stroke : entries.values()) {
                Set<Cell> occupied = new HashSet<>();
                Cell a = Cell.at(stroke.dimension(), stroke.firstPoint());
                for (Vec3 point : stroke.points()) {
                    Cell b = Cell.at(stroke.dimension(), point);
                    for (int x = Math.min(a.x, b.x); x <= Math.max(a.x, b.x); x++) {
                        for (int z = Math.min(a.z, b.z); z <= Math.max(a.z, b.z); z++) {
                            occupied.add(new Cell(a.dimension, x, z));
                        }
                    }
                    a = b;
                }
                for (Cell cell : occupied) columns.computeIfAbsent(cell, k -> new ArrayList<>()).add(stroke);
            }
        }
    }

    List<BrushStroke> around(Cell cell) {
        return nearby.computeIfAbsent(cell, center -> {
            Set<BrushStroke> result = new LinkedHashSet<>();
            int radius = (int)Math.ceil(BrushLimits.DISPLAY_ENTER_DISTANCE / 32);
            for (int x = center.x - radius; x <= center.x + radius; x++) {
                for (int z = center.z - radius; z <= center.z + radius; z++) {
                    result.addAll(columns.getOrDefault(new Cell(center.dimension, x, z), List.of()));
                }
            }
            return List.copyOf(result);
        });
    }
}
