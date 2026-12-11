package me.primaryuan.carpet.magicbrush;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** 笔触材质：手持物品 ↔ 材质串（dye:颜色 / block:方块ID / item:物品ID） */
public final class BrushMaterials {

    /** 空手默认材质 */
    public static final String DEFAULT = "dye:white";

    private BrushMaterials() {}

    /** 手持物品 → 笔触材质；空手为白色染料 */
    public static String fromItem(ItemStack stack) {
        if (stack.isEmpty()) {
            return DEFAULT;
        }
        Item item = stack.getItem();
        //#if MC >= 260102
        //$$ // 26.1.2+ 染料为普通物品 + DYE 组件，不再使用 DyeItem 子类
        //$$ net.minecraft.world.item.DyeColor dye = stack.get(
        //$$         net.minecraft.core.component.DataComponents.DYE);
        //$$ if (dye != null) {
        //$$     return "dye:" + dye.getName();
        //$$ }
        //#else
        if (item instanceof DyeItem dyeItem) {
            return "dye:" + dyeItem.getDyeColor().getName();
        }
        //#endif
        if (item instanceof BlockItem blockItem) {
            return "block:" + blockId(blockItem.getBlock());
        }
        return "item:" + itemId(item);
    }

    static String itemMaterial(ItemStack stack) {
        return stack.isEmpty() ? DEFAULT : "item:" + itemId(stack.getItem());
    }

    /** 材质语法校验（存档读取用，只查格式与染料名，不查注册表） */
    public static boolean isValidSyntax(String material) {
        if (material.startsWith("dye:") || material.startsWith("ink:")) {
            return BrushColors.isValid(material.substring(4));
        }
        if (material.startsWith("block:") || material.startsWith("item:")) {
            String id = material.substring(material.indexOf(':') + 1);
            return id.matches("[a-z0-9._-]+:[a-z0-9/._-]+");
        }
        return false;
    }

    /** 材质 → 方块外观（dye 对应混凝土，block 对应默认方块态；item 返回 null） */
    public static BlockState blockFor(String material) {
        if (material.startsWith("dye:") || material.startsWith("ink:")) {
            net.minecraft.world.item.DyeColor dye = BrushColors.byName(material.substring(4));
            return dye == null ? null : BrushColors.concreteFor(dye);
        }
        if (material.startsWith("block:")) {
            Block block = blockById(material.substring(6));
            return block == null ? null : block.defaultBlockState();
        }
        return null;
    }

    /** 材质 → 物品外观（item 返回 1 个物品；其余 null） */
    public static ItemStack itemFor(String material) {
        if (material.startsWith("item:")) {
            Item item = itemById(material.substring(5));
            return item == null ? null : new ItemStack(item);
        }
        return null;
    }

    /** 材质串的玩家可读名（去前缀与 minecraft: 命名空间） */
    public static String describe(String material) {
        String rest = material.substring(material.indexOf(':') + 1);
        if (rest.startsWith("minecraft:")) {
            rest = rest.substring("minecraft:".length());
        }
        return rest;
    }

    private static String itemId(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    private static String blockId(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }

    private static Block blockById(String raw) {
        if (!BuiltInRegistries.BLOCK.containsKey(parseId(raw))) {
            return null;
        }
        //#if MC >= 12103
        return BuiltInRegistries.BLOCK.getValue(parseId(raw));
        //#else
        //$$ return BuiltInRegistries.BLOCK.get(parseId(raw));
        //#endif
    }

    private static Item itemById(String raw) {
        if (!BuiltInRegistries.ITEM.containsKey(parseId(raw))) {
            return null;
        }
        //#if MC >= 12103
        return BuiltInRegistries.ITEM.getValue(parseId(raw));
        //#else
        //$$ return BuiltInRegistries.ITEM.get(parseId(raw));
        //#endif
    }

    //#if MC >= 12111
    private static net.minecraft.resources.Identifier parseId(String raw) {
        return net.minecraft.resources.Identifier.parse(raw);
    }
    //#else
    //$$ private static net.minecraft.resources.ResourceLocation parseId(String raw) {
    //$$     return net.minecraft.resources.ResourceLocation.parse(raw);
    //$$ }
    //#endif
}
