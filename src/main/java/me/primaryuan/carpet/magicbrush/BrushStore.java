package me.primaryuan.carpet.magicbrush;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;


/**
 * 画作存档：{@code <存档>/carpet-pry-addition/magicbrush.json}，跟随世界备份。
 *
 * <p>显式 JSON 解析（不反射反序列化游戏对象）；事务保存：候选数据校验 →
 * 写临时文件 → 原子替换正式文件 → 成功后才允许调用方变更内存与历史。
 * 原子替换失败明确报错，不退回直接覆盖。结构性损坏进入只读故障状态，
 * 保留磁盘原文，禁止后续提交覆盖为空文件。</p>
 */
public class BrushStore {

    public enum LoadStatus { OK, READ_ONLY, BROKEN }

    public record LoadResult(LoadStatus status, String detail, List<BrushStroke> strokes) {}

    public enum SaveStatus { SUCCESS, READ_ONLY, INVALID_DATA, IO_FAILURE }

    public record SaveResult(SaveStatus status, String detail) {}

    /** 磁盘访问窄接口：故障注入点 */
    public interface IO {
        boolean exists();

        long size() throws IOException;

        byte[] read() throws IOException;

        void write(Path target, byte[] data) throws IOException;

        void atomicMove(Path from, Path to) throws IOException;
    }

    /**
     * 存档结构版本沿用 2：本轮的贴面法线以可选字段 {@code normal} 追加写入，
     * 旧版 v2 读取时忽略未知字段，回退不会因版本号升高进入只读。
     * 代价是旧版重新保存会丢掉法线（笔画退化为空中朝向），但不影响画作数据。
     */
    private static final int SCHEMA_VERSION = 2;
    private static final int SCHEMA_VERSION_LEGACY = 1;

    private final Path file;
    private final IO io;
    private boolean readOnly;

    public BrushStore(Path file, IO io) {
        this.file = file;
        this.io = io;
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    public LoadResult load() {
        try {
            if (!io.exists()) {
                return new LoadResult(LoadStatus.OK, "empty", List.of());
            }
            if (io.size() > BrushLimits.MAX_FILE_BYTES) {
                readOnly = true;
                return new LoadResult(LoadStatus.BROKEN, "file exceeds size limit", List.of());
            }
            JsonObject root = JsonParser.parseString(new String(io.read(), StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has("version") || root.get("version").isJsonNull()) {
                readOnly = true;
                return new LoadResult(LoadStatus.BROKEN, "missing schema version", List.of());
            }
            int version = root.get("version").getAsInt();
            if (version > SCHEMA_VERSION) {
                readOnly = true;
                return new LoadResult(LoadStatus.READ_ONLY, "schema " + version + " > " + SCHEMA_VERSION, List.of());
            }
            if (version < SCHEMA_VERSION_LEGACY || version > SCHEMA_VERSION || !root.has("data")) {
                readOnly = true;
                return new LoadResult(LoadStatus.BROKEN, "unsupported schema " + version, List.of());
            }
            JsonObject data = root.getAsJsonObject("data");
            if (!data.has("strokes") || !data.get("strokes").isJsonArray()) {
                readOnly = true;
                return new LoadResult(LoadStatus.BROKEN, "missing strokes array", List.of());
            }
            List<BrushStroke> strokes = parseStrokes(data.getAsJsonArray("strokes"), version);
            return new LoadResult(LoadStatus.OK, "loaded " + strokes.size(), strokes);
        } catch (Exception e) {
            readOnly = true;
            return new LoadResult(LoadStatus.BROKEN, e.getClass().getSimpleName() + ": " + e.getMessage(), List.of());
        }
    }

    private List<BrushStroke> parseStrokes(JsonArray array, int version) {
        List<BrushStroke> strokes = new ArrayList<>();
        HashSet<UUID> seenIds = new HashSet<>();
        for (JsonElement el : array) {
            JsonObject o = el.getAsJsonObject();
            UUID id = UUID.fromString(requireString(o, "id"));
            if (!seenIds.add(id)) {
                throw new IllegalArgumentException("duplicate stroke id " + id);
            }
            UUID owner = UUID.fromString(requireString(o, "owner"));
            String dimension = requireString(o, "dimension");
            if (!dimension.matches("[a-z0-9._-]+:[a-z0-9/._-]+")) {
                throw new IllegalArgumentException("bad dimension " + dimension);
            }
            long createdAt = o.get("createdAt").getAsLong();
            String material;
            if (version == SCHEMA_VERSION_LEGACY) {
                // v1 只有染料色名，迁移为 dye: 材质
                material = "dye:" + requireString(o, "color");
            } else {
                material = requireString(o, "material");
                if (material.startsWith("dye:") && o.has("flatInk") && o.get("flatInk").getAsBoolean()) {
                    material = "ink:" + material.substring(4);
                }
            }
            if (!BrushMaterials.isValidSyntax(material)) {
                throw new IllegalArgumentException("bad material " + material);
            }
            float width = o.get("width").getAsFloat();
            if (!BrushLimits.widthInLimits(width)) {
                throw new IllegalArgumentException("bad width " + width);
            }
            Vec3 normal = parseNormal(o);
            if (normal == null && o.has("normal")) {
                throw new IllegalArgumentException("bad normal");
            }
            JsonArray points = o.getAsJsonArray("points");
            if (points.size() < 2 || points.size() > BrushLimits.MAX_STROKE_SEGMENTS + 1) {
                throw new IllegalArgumentException("bad point count " + points.size());
            }
            List<Vec3> pts = new ArrayList<>(points.size());
            for (JsonElement pe : points) {
                JsonArray pa = pe.getAsJsonArray();
                if (pa.size() != 3) {
                    throw new IllegalArgumentException("point must have 3 coords");
                }
                double x = pa.get(0).getAsDouble();
                double y = pa.get(1).getAsDouble();
                double z = pa.get(2).getAsDouble();
                if (!BrushLimits.isFinite(x) || !BrushLimits.isFinite(y) || !BrushLimits.isFinite(z)) {
                    throw new IllegalArgumentException("non-finite coordinate");
                }
                if (Math.abs(x) > BrushLimits.MAX_COORD || Math.abs(z) > BrushLimits.MAX_COORD
                        || Math.abs(y) > BrushLimits.MAX_Y) {
                    throw new IllegalArgumentException("coordinate out of range");
                }
                pts.add(new Vec3(x, y, z));
            }
            for (int i = 1; i < pts.size(); i++) {
                if (pts.get(i).distanceTo(pts.get(i - 1)) > BrushLimits.MAX_SEGMENT_LENGTH) {
                    throw new IllegalArgumentException("segment too long at index " + i);
                }
            }
            strokes.add(new BrushStroke(id, owner, dimension, createdAt, material, width, normal, pts));
        }
        String error = validationError(strokes);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        return strokes;
    }

    /** 读取可选贴面法线：缺省为 null（空中）；存在但非法返回 null 由调用方报错 */
    private static Vec3 parseNormal(JsonObject o) {
        if (!o.has("normal") || o.get("normal").isJsonNull()) {
            return null;
        }
        JsonArray na = o.getAsJsonArray("normal");
        if (na.size() != 3) {
            return null;
        }
        double x = na.get(0).getAsDouble();
        double y = na.get(1).getAsDouble();
        double z = na.get(2).getAsDouble();
        if (!BrushLimits.isFinite(x) || !BrushLimits.isFinite(y) || !BrushLimits.isFinite(z)) {
            return null;
        }
        return BrushGeometry.normalizeNormal(new Vec3(x, y, z));
    }

    /**
     * 读、写共用的完整数据约束。返回 null 表示可安全落盘/加载。
     * 单人每维度预算属于运行时提交约束，不在这里检查：旧存档可能合法超限，
     * 读取时不能因为新规则把整份画作锁死。
     */
    public static String validationError(List<BrushStroke> strokes) {
        if (strokes == null) {
            return "null stroke list";
        }
        HashSet<UUID> seenIds = new HashSet<>();
        int totalSegments = 0;
        for (int index = 0; index < strokes.size(); index++) {
            BrushStroke s = strokes.get(index);
            if (s == null) {
                return "null stroke at index " + index;
            }
            if (s.id() == null || s.owner() == null) {
                return "missing stroke id/owner at index " + index;
            }
            if (!seenIds.add(s.id())) {
                return "duplicate stroke id " + s.id();
            }
            if (s.dimension() == null || !s.dimension().matches("[a-z0-9._-]+:[a-z0-9/._-]+")) {
                return "bad dimension " + s.dimension();
            }
            if (s.material() == null || !BrushMaterials.isValidSyntax(s.material())) {
                return "bad material " + s.material();
            }
            if (!BrushLimits.widthInLimits(s.width())) {
                return "bad width " + s.width();
            }
            if (s.normal() != null && !BrushGeometry.isValidNormal(s.normal())) {
                return "bad normal at stroke " + s.id();
            }
            List<Vec3> points = s.points();
            if (points.size() < 2 || points.size() > BrushLimits.MAX_STROKE_SEGMENTS + 1) {
                return "bad point count " + points.size();
            }
            for (int i = 0; i < points.size(); i++) {
                if (!BrushLimits.pointInLimits(points.get(i))) {
                    return "coordinate out of range at point " + i;
                }
                if (i > 0 && points.get(i).distanceTo(points.get(i - 1)) > BrushLimits.MAX_SEGMENT_LENGTH) {
                    return "segment too long at index " + i;
                }
            }
            totalSegments += s.segmentCount();
            if (totalSegments > BrushLimits.MAX_TOTAL_SEGMENTS) {
                return "total segments over budget";
            }
        }
        return null;
    }

    private static String requireString(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            throw new IllegalArgumentException("missing field " + key);
        }
        return o.get(key).getAsString();
    }

    /** 事务保存：候选校验（与读取同一约束）→ 序列化字节上限 → 临时文件 → 原子替换。 */
    public SaveResult writeCandidate(List<BrushStroke> strokes) {
        if (readOnly) {
            return new SaveResult(SaveStatus.READ_ONLY, "store is read-only");
        }
        String invalid = validationError(strokes);
        if (invalid != null) {
            return new SaveResult(SaveStatus.INVALID_DATA, invalid);
        }
        byte[] payload;
        try {
            payload = serialize(strokes);
        } catch (Exception e) {
            return new SaveResult(SaveStatus.IO_FAILURE, "serialize: " + e.getMessage());
        }
        if (payload.length > BrushLimits.MAX_FILE_BYTES) {
            return new SaveResult(SaveStatus.INVALID_DATA,
                    "serialized size " + payload.length + " exceeds " + BrushLimits.MAX_FILE_BYTES);
        }
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            io.write(temp, payload);
            io.atomicMove(temp, file);
            return new SaveResult(SaveStatus.SUCCESS, "saved " + strokes.size());
        } catch (Exception e) {
            return new SaveResult(SaveStatus.IO_FAILURE, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private byte[] serialize(List<BrushStroke> strokes) {
        JsonObject data = new JsonObject();
        JsonArray array = new JsonArray();
        for (BrushStroke s : strokes) {
            JsonObject o = new JsonObject();
            o.addProperty("id", s.id().toString());
            o.addProperty("owner", s.owner().toString());
            o.addProperty("dimension", s.dimension());
            o.addProperty("createdAt", s.createdAt());
            boolean ink = s.material().startsWith("ink:");
            o.addProperty("material", ink ? "dye:" + s.material().substring(4) : s.material());
            if (ink) o.addProperty("flatInk", true);
            o.addProperty("width", s.width());
            if (s.normal() != null) {
                JsonArray na = new JsonArray();
                na.add(s.normal().x);
                na.add(s.normal().y);
                na.add(s.normal().z);
                o.add("normal", na);
            }
            JsonArray pts = new JsonArray();
            for (Vec3 p : s.points()) {
                JsonArray pa = new JsonArray();
                pa.add(p.x);
                pa.add(p.y);
                pa.add(p.z);
                pts.add(pa);
            }
            o.add("points", pts);
            array.add(o);
        }
        data.add("strokes", array);
        JsonObject root = new JsonObject();
        root.addProperty("version", SCHEMA_VERSION);
        root.add("data", data);
        return root.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 默认真实磁盘 IO */
    public static IO realIO(Path file) {
        return new IO() {
            @Override
            public boolean exists() {
                return Files.exists(file);
            }

            @Override
            public long size() throws IOException {
                return Files.size(file);
            }

            @Override
            public byte[] read() throws IOException {
                return Files.readAllBytes(file);
            }

            @Override
            public void write(Path target, byte[] data) throws IOException {
                Files.createDirectories(target.getParent());
                Files.write(target, data);
            }

            @Override
            public void atomicMove(Path from, Path to) throws IOException {
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }
        };
    }
}
