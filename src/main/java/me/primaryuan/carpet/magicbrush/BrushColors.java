package me.primaryuan.carpet.magicbrush;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** 颜色名 ↔ 混凝土方块映射 */
public final class BrushColors {

    private BrushColors() {}

    /** 颜色名解析为 DyeColor，无效返回 null */
    public static DyeColor byName(String name) {
        String norm = BrushLimits.normalizeColor(name);
        for (DyeColor dye : DyeColor.values()) {
            if (dye.getName().equals(norm)) {
                return dye;
            }
        }
        return null;
    }

    public static boolean isValid(String name) {
        return byName(name) != null;
    }

    /** DyeColor → 混凝土方块（26.2 起 Blocks.CONCRETE.pick(DyeColor)，更早为个体常量） */
    public static BlockState concreteFor(DyeColor dye) {
        //#if MC >= 260200
        //$$ return Blocks.CONCRETE.pick(dye).defaultBlockState();
        //#else
        Block block = switch (dye) {
            case WHITE -> Blocks.WHITE_CONCRETE;
            case ORANGE -> Blocks.ORANGE_CONCRETE;
            case MAGENTA -> Blocks.MAGENTA_CONCRETE;
            case LIGHT_BLUE -> Blocks.LIGHT_BLUE_CONCRETE;
            case YELLOW -> Blocks.YELLOW_CONCRETE;
            case LIME -> Blocks.LIME_CONCRETE;
            case PINK -> Blocks.PINK_CONCRETE;
            case GRAY -> Blocks.GRAY_CONCRETE;
            case LIGHT_GRAY -> Blocks.LIGHT_GRAY_CONCRETE;
            case CYAN -> Blocks.CYAN_CONCRETE;
            case PURPLE -> Blocks.PURPLE_CONCRETE;
            case BLUE -> Blocks.BLUE_CONCRETE;
            case BROWN -> Blocks.BROWN_CONCRETE;
            case GREEN -> Blocks.GREEN_CONCRETE;
            case RED -> Blocks.RED_CONCRETE;
            case BLACK -> Blocks.BLACK_CONCRETE;
        };
        return block.defaultBlockState();
        //#endif
    }
}
