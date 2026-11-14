package me.primaryuan.carpet.handler.fakegames;

import java.util.List;

/**
 * 小游戏类型。id 同时是 /fakegame create 的参数与三语 lang 键片段
 * （carpetprimaryuan.fakegames.game.&lt;id&gt;.name/.desc/.win）。
 */
public enum GameType {
    GRASS_IS_LAVA("grass_is_lava", 2, 16, true, false),
    RISING_LAVA("rising_lava", 2, 16, true, false),
    RED_LIGHT_GREEN_LIGHT("red_light_green_light", 2, 16, true, false),
    RANDOM_BANS("random_bans", 2, 16, true, false),
    SAFE_SPOT("safe_spot", 2, 16, false, false),
    HIDE_AND_SEEK("hide_and_seek", 2, 16, false, false),
    TAG("tag", 3, 16, false, false),
    HOT_POTATO("hot_potato", 3, 16, true, false),
    KING_OF_THE_HILL("king_of_the_hill", 2, 16, false, false),
    CHARADES("charades", 3, 16, false, false),
    SHOOTING("shooting", 1, 8, false, true),
    ELYTRA("elytra", 1, 8, false, true),
    MURDER_MYSTERY("murder_mystery", 4, 8, false, false),
    WEREWOLF("werewolf", 6, 12, false, false),
    SNAKE("snake", 2, 8, false, false),
    DRAW_GUESS("draw_guess", 3, 8, false, false);

    public final String id;
    public final int minPlayers;
    public final int maxPlayers;
    /** 淘汰后自动按“仅剩一人”结算胜负（积分制/无淘汰游戏为 false，由玩法自行收尾） */
    public final boolean autoLastStanding;
    /** 允许单人开始（训练类玩法） */
    public final boolean training;

    GameType(String id, int minPlayers, int maxPlayers, boolean autoLastStanding, boolean training) {
        this.id = id;
        this.minPlayers = minPlayers;
        this.maxPlayers = maxPlayers;
        this.autoLastStanding = autoLastStanding;
        this.training = training;
    }

    public static GameType byId(String id) {
        for (GameType type : values()) {
            if (type.id.equals(id)) {
                return type;
            }
        }
        return null;
    }

    public String nameKey() {
        return "carpetprimaryuan.fakegames.game." + id + ".name";
    }

    public String descKey() {
        return "carpetprimaryuan.fakegames.game." + id + ".desc";
    }

    public String winKey() {
        return "carpetprimaryuan.fakegames.game." + id + ".win";
    }

    /** 玩家可调设置；空列表表示无设置。数值项保留快捷档位，同时允许范围内自定义。 */
    public List<Setting> settings() {
        return switch (this) {
            case GRASS_IS_LAVA -> List.of(
                    new Setting("mode", "fixed", List.of("fixed", "rotate")),
                    new Setting("hazard", "grass_block", List.of(
                            "grass_block", "dirt", "stone", "sand", "red_sand", "gravel",
                            "oak_planks", "clay", "snow_block", "water")),
                    num("interval", "15", List.of("10", "15", "20", "30"), 5, 120),
                    num("evacuate", "5", List.of("3", "5", "8"), 1, 30));
            case RISING_LAVA -> List.of(
                    new Setting("display", "particles", List.of("particles", "blocks", "flood")),
                    num("start_offset", "6", List.of("4", "6", "8", "12"), 1, 32),
                    num("rise_seconds", "5", List.of("3", "5", "8"), 1, 60),
                    new Setting("accelerate", "true", List.of("true", "false")),
                    num("max_rise_seconds", "2", List.of("1", "2", "3"), 1, 60));
            case RED_LIGHT_GREEN_LIGHT -> List.of(
                    num("start_radius", "6", List.of("5", "6", "8"), 4, 32),
                    new Setting("goal", "auto", List.of("auto", "manual")));
            case RANDOM_BANS -> List.of(
                    new Setting("actions", "all", List.of("all", "basic", "oneshot")),
                    num("round_seconds", "15", List.of("12", "15", "20"), 5, 120));
            case SAFE_SPOT -> List.of(
                    num("spots", "auto", List.of("auto", "1", "2", "3", "4"), 1, 4),
                    num("rounds", "8", List.of("6", "8", "10"), 1, 30),
                    num("round_seconds", "15", List.of("10", "15", "20"), 5, 120));
            case HIDE_AND_SEEK -> List.of(
                    new Setting("mode", "classic", List.of("classic", "shrink", "herb")),
                    new Setting("assign", "fair", List.of("fair", "random", "host")),
                    num("hide_seconds", "60", List.of("30", "45", "60"), 10, 600),
                    num("seek_seconds", "180", List.of("120", "180", "240"), 30, 1800));
            case TAG -> List.of(
                    new Setting("mode", "freeze", List.of("freeze", "infection")),
                    dec("rescue_seconds", "1", List.of("0.5", "1", "1.5"), 0.5, 10),
                    num("duration", "180", List.of("120", "180", "240"), 30, 1800));
            case HOT_POTATO -> List.of(
                    num("fuse", "30", List.of("20", "30", "45"), 10, 300),
                    num("pass_lock", "2", List.of("1", "2", "3"), 0, 10));
            case KING_OF_THE_HILL -> List.of(
                    new Setting("mode", "single", List.of("single", "rotate", "simultaneous")),
                    num("points", "1", List.of("1", "2", "3", "4"), 1, 4),
                    num("rotate_seconds", "30", List.of("20", "30", "45"), 10, 300),
                    num("duration", "180", List.of("120", "180", "240"), 30, 1800));
            case CHARADES -> List.of(
                    num("rounds", "8", List.of("6", "8", "10"), 1, 30));
            case SHOOTING -> List.of(
                    new Setting("mode", "training", List.of("training", "speed", "accuracy", "versus")),
                    new Setting("targets", "both", List.of("fixed", "moving", "both")),
                    new Setting("weapon", "rifle", List.of("pistol", "rifle", "particle")),
                    dec("target_size", "1.5", List.of("1", "1.5", "2"), 1.0, 3),
                    num("duration", "60", List.of("45", "60", "90"), 20, 1800),
                    num("target_count", "10", List.of("10", "15", "20"), 1, 50),
                    num("shots", "20", List.of("10", "20", "30"), 1, 100));
            case ELYTRA -> List.of(
                    new Setting("mode", "rings", List.of("rings", "collect")),
                    num("duration", "180", List.of("120", "180", "240"), 30, 1800),
                    num("rings", "8", List.of("6", "8", "10"), 3, 30));
            case MURDER_MYSTERY -> List.of(
                    new Setting("script", "default", List.of("default")),
                    num("round_seconds", "60", List.of("45", "60", "90"), 5, 120));
            case WEREWOLF -> List.of(
                    num("day_seconds", "60", List.of("45", "60", "90"), 10, 300),
                    num("night_seconds", "30", List.of("20", "30", "45"), 10, 300));
            case SNAKE -> List.of(
                    new Setting("speed", "normal", List.of("normal", "fast")),
                    num("max_length", "20", List.of("10", "20", "30"), 5, 30),
                    num("food_count", "12", List.of("8", "12", "16"), 4, 32));
            case DRAW_GUESS -> List.of(
                    new Setting("mode", "classic", List.of("classic", "relay", "same")),
                    num("rounds", "3", List.of("3", "5"), 1, 30));
        };
    }

    private static Setting num(String key, String def, List<String> choices,
                               double min, double max) {
        return new Setting(key, def, choices, min, max, true);
    }

    private static Setting dec(String key, String def, List<String> choices,
                               double min, double max) {
        return new Setting(key, def, choices, min, max, false);
    }

    /** 是否需要场地限制；猜词/剧本类不强制圈地。 */
    public boolean requiresArea() {
        return switch (this) {
            case CHARADES, MURDER_MYSTERY, WEREWOLF, DRAW_GUESS -> false;
            default -> true;
        };
    }

    /** 成绩比较指标：积分、用时或存活；仅用于结果展示与榜单说明。 */
    public Metric metric() {
        return metric(null);
    }

    /** 按模式区分指标：射击速度赛与鞘翅穿环按时用，其余按积分/存活。 */
    public Metric metric(String mode) {
        return switch (this) {
            case RED_LIGHT_GREEN_LIGHT -> Metric.TIME;
            case ELYTRA -> "collect".equals(mode) ? Metric.SCORE : Metric.TIME;
            case SHOOTING -> "speed".equals(mode) ? Metric.TIME : Metric.SCORE;
            case GRASS_IS_LAVA, RISING_LAVA, HOT_POTATO -> Metric.SURVIVAL;
            default -> Metric.SCORE;
        };
    }

    public enum Metric {
        SCORE,
        TIME,
        SURVIVAL
    }

    /** 影响成绩可比性的设置键；分组时只比较相同条件的成绩。 */
    public List<String> scoreKeys() {
        return switch (this) {
            case GRASS_IS_LAVA -> List.of("mode", "hazard", "interval", "evacuate");
            case RISING_LAVA -> List.of("start_offset", "rise_seconds", "accelerate", "max_rise_seconds");
            case RED_LIGHT_GREEN_LIGHT -> List.of("start_radius", "goal");
            case RANDOM_BANS -> List.of("actions", "round_seconds");
            case SAFE_SPOT -> List.of("spots", "rounds", "round_seconds");
            case HIDE_AND_SEEK -> List.of("mode", "assign", "hide_seconds", "seek_seconds");
            case TAG -> List.of("mode", "rescue_seconds", "duration");
            case HOT_POTATO -> List.of("fuse", "pass_lock");
            case KING_OF_THE_HILL -> List.of("mode", "points", "rotate_seconds", "duration");
            case CHARADES -> List.of("rounds");
            case SHOOTING -> List.of("mode", "targets", "weapon", "target_size",
                    "duration", "target_count", "shots");
            case ELYTRA -> List.of("mode", "duration", "rings");
            case SNAKE -> List.of("speed", "max_length", "food_count");
            case MURDER_MYSTERY -> List.of("script", "round_seconds");
            case WEREWOLF -> List.of("day_seconds", "night_seconds");
            case DRAW_GUESS -> List.of("mode", "rounds");
        };
    }

    /** 当前模式下真正适用的设置；准备页与参数页只显示这一份。 */
    public List<Setting> visibleSettings(String mode) {
        List<Setting> all = settings();
        return switch (this) {
            case GRASS_IS_LAVA -> "rotate".equals(mode)
                    ? all.stream().filter(s -> !"hazard".equals(s.key())).toList()
                    : all.stream().filter(s -> !"interval".equals(s.key())).toList();
            case KING_OF_THE_HILL -> switch (mode == null ? "single" : mode) {
                case "simultaneous" -> all.stream()
                        .filter(s -> !"rotate_seconds".equals(s.key())).toList();
                case "rotate" -> all;
                default -> all.stream()
                        .filter(s -> !"rotate_seconds".equals(s.key()) && !"points".equals(s.key()))
                        .toList();
            };
            case SHOOTING -> switch (mode == null ? "training" : mode) {
                case "speed" -> all.stream()
                        .filter(s -> !"shots".equals(s.key()))
                        .toList();
                case "accuracy" -> all.stream()
                        .filter(s -> !"target_count".equals(s.key()))
                        .toList();
                default -> all.stream()
                        .filter(s -> !"target_count".equals(s.key()) && !"shots".equals(s.key()))
                        .toList();
            };
            default -> all;
        };
    }

    /** 不可用原因（缺依赖/未完成适配）；null 表示可创建。 */
    public String unavailableKey() {
        return switch (this) {
            // 神笔马良仍在独立活动分支、未进入 master，不能把未验收能力带入假游戏
            case DRAW_GUESS -> "carpetprimaryuan.fakegames.unavailable.magicbrush";
            case MURDER_MYSTERY -> "carpetprimaryuan.fakegames.unavailable.script";
            case WEREWOLF -> "carpetprimaryuan.fakegames.unavailable.werewolf";
            default -> null;
        };
    }

    /**
     * 设置定义：choices 是快捷档位；数值项同时接受 [min, max] 内的自定义值。
     * 非数值项仍只接受 choices（或自由文本，由玩法校验）。
     */
    public record Setting(String key, String def, List<String> choices,
                          double min, double max, boolean integer) {
        public Setting(String key, String def, List<String> choices) {
            this(key, def, choices, Double.NaN, Double.NaN, true);
        }

        public Setting(String key, String def, List<String> choices, double min, double max) {
            this(key, def, choices, min, max, true);
        }

        public String labelKey() {
            return "carpetprimaryuan.fakegames.setting." + key;
        }

        public boolean numeric() {
            return !Double.isNaN(min) && !Double.isNaN(max);
        }

        public boolean accepts(String value) {
            if (value == null) {
                return false;
            }
            if (choices.contains(value)) {
                return true;
            }
            if (!numeric()) {
                return false;
            }
            try {
                if (integer) {
                    long parsed = Long.parseLong(value);
                    return parsed >= (long) Math.ceil(min) && parsed <= (long) Math.floor(max);
                }
                double parsed = Double.parseDouble(value);
                return parsed >= min && parsed <= max;
            } catch (RuntimeException e) {
                return false;
            }
        }
    }
}
