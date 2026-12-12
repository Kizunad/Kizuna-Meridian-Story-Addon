package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.fabric.TempleMarkets.Site;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Stall;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;

/**
 * 灯下柜台上摆的货：看货时把那件货的实物样子（原版物品展示实体，拿的是货的副本，真货仍在摊主背囊里）摆到柜台一格上。
 * 卖掉就撤，散场全撤。展示实体只认标签，不进存档逻辑：散场时按庙的范围扫一遍。
 */
final class GhostWares {
    static final String TAG = "meridian_story.ghost_ware";
    private static final float SCALE = 0.55F;
    private static final double LIFT = 0.02;
    private static final int SCAN_UP = 1;
    private static final int SCAN_DOWN = 1;

    private GhostWares() { }

    private static String label(Site site, Stall stall, int lot) {
        return TAG + "/" + site.visit() + "/" + stall.name() + "/" + lot;
    }

    static boolean shown(ServerLevel level, Site site, Stall stall, int lot) {
        return !level.getEntitiesOfClass(Display.ItemDisplay.class, bounds(site),
                entity -> entity.entityTags().contains(label(site, stall, lot))).isEmpty();
    }

    /** 把这件货摆到柜台第 lot 格（格不够就从头再摆）。已经摆着就不再摆。 */
    static void show(ServerLevel level, Site site, Stall stall, int lot, ItemStack stack) {
        if (shown(level, site, stall, lot)) {
            return;
        }
        var cells = site.counter(stall);
        var cell = cells.get(Math.floorMod(lot, cells.size()));
        double top = surface(level, cell);
        var display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
        if (display == null) {
            return;
        }
        display.setPos(cell.getX() + 0.5, top + LIFT, cell.getZ() + 0.5);
        display.getSlot(0).set(stack.copyWithCount(1));
        // 原版没有公开的缩放与展示方式接口，借存档字段写进去：躺平的地面样式、略缩小，朝摊主前方。
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        display.saveWithoutId(output);
        var tag = output.buildResult();
        tag.putString("item_display", "ground");
        tag.putString("billboard", "fixed");
        var transform = new CompoundTag();
        transform.put("translation", floats(0, 0, 0));
        transform.put("left_rotation", floats(0, 0, 0, 1));
        transform.put("right_rotation", floats(0, 0, 0, 1));
        transform.put("scale", floats(SCALE, SCALE, SCALE));
        tag.put("transformation", transform);
        display.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        display.setYRot(site.facing(stall));
        display.addTag(TAG);
        display.addTag(label(site, stall, lot));
        level.addFreshEntity(display);
    }

    private static ListTag floats(float... values) {
        var list = new ListTag();
        for (float value : values) {
            list.add(FloatTag.valueOf(value));
        }
        return list;
    }

    /** 这一格顶面的高度：从上往下找第一块有碰撞面的方块（柜台、木桶、铁砧、地面）。 */
    static double surface(ServerLevel level, BlockPos cell) {
        for (int up = SCAN_UP; up >= -SCAN_DOWN; up--) {
            var pos = cell.above(up);
            var shape = level.getBlockState(pos).getCollisionShape(level, pos);
            if (!shape.isEmpty() && shape.max(net.minecraft.core.Direction.Axis.Y) <= 1.0) {
                return pos.getY() + shape.max(net.minecraft.core.Direction.Axis.Y);
            }
        }
        return cell.getY();
    }

    static void remove(ServerLevel level, Site site, Stall stall, int lot) {
        level.getEntitiesOfClass(Display.ItemDisplay.class, bounds(site),
                entity -> entity.entityTags().contains(label(site, stall, lot))).forEach(Display::discard);
    }

    /** 散场：庙范围里所有鬼市摆货一并撤走。 */
    static void clear(ServerLevel level, TempleMarkets.Site site) {
        level.getEntitiesOfClass(Display.ItemDisplay.class, bounds(site),
                entity -> entity.entityTags().contains(TAG)).forEach(Display::discard);
    }

    private static AABB bounds(Site site) {
        var layout = site.layout();
        return AABB.encapsulatingFullBlocks(layout.origin(), layout.end()).inflate(TempleMarkets.YARD_REACH);
    }
}
