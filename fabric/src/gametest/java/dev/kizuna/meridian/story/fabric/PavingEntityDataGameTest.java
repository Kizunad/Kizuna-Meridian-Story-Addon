package dev.kizuna.meridian.story.fabric;

import java.util.List;
import java.util.function.BiFunction;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;

/**
 * 铺设落格带 {@code UPDATE_SKIP_ON_PLACE | UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS}（12-08 起，为不卡主线程）以后，
 * 模板里方块实体的数据照样装上：容器战利品表、刷怪笼刷什么、告示牌的字。三条铺设路子（嵌入模板、道具格、擂台格）各落一遍。
 * 另有一条：压掉世界生成留下的 DUMMY 待建实体时，待建条目一并清掉，不留到区块走刻时再打警告。
 */
public final class PavingEntityDataGameTest {
    /** 三条落格路子：在 pos 一带落一格模板（连 nbt），给出实际落在哪。 */
    private static List<BiFunction<BlockPos, StructureBlockInfo, BlockPos>> paths(ServerLevel level) {
        return List.of(
                (pos, cell) -> {
                    EmbeddedTemplate.place(level, pos, cell);
                    return pos;
                },
                (pos, cell) -> {
                    PropCells.put(level, pos, cell.state(), cell.nbt());
                    return pos;
                },
                (pos, cell) -> {
                    var plot = new LeitaiPlot(pos, Rotation.NONE);
                    plot.placeCell(level, cell);
                    return plot.world(cell.pos());
                });
    }

    private static final String[] PATH_NAMES = {"EmbeddedTemplate.place", "PropCells.put", "LeitaiPlot.placeCell"};

    /** 模板格里的 nbt：拿原版方块实体存一份，和结构模板存的是同一套字段。 */
    private static CompoundTag saved(ServerLevel level, BlockEntity entity) {
        return entity.saveWithoutMetadata(level.registryAccess());
    }

    private static void each(GameTestHelper test, BlockState state, CompoundTag nbt, Check check) {
        var level = test.getLevel();
        var paths = paths(level);
        for (int i = 0; i < paths.size(); i++) {
            var pos = paths.get(i).apply(test.absolutePos(new BlockPos(1 + 2 * i, 2, 1)),
                    new StructureBlockInfo(BlockPos.ZERO, state, nbt));
            test.assertTrue(level.getBlockState(pos).is(state.getBlock()), PATH_NAMES[i] + "：方块没落下");
            var entity = level.getBlockEntity(pos);
            test.assertTrue(entity != null, PATH_NAMES[i] + "：没有方块实体");
            check.verify(PATH_NAMES[i], entity);
        }
    }

    @FunctionalInterface
    private interface Check {
        void verify(String path, BlockEntity entity);
    }

    @GameTest
    public void chestLootTableIsKept(GameTestHelper test) {
        var level = test.getLevel();
        var state = Blocks.CHEST.defaultBlockState();
        var source = new ChestBlockEntity(BlockPos.ZERO, state);
        source.setLootTable(BuiltInLootTables.SIMPLE_DUNGEON, 1209L);
        var nbt = saved(level, source);
        each(test, state, nbt, (path, entity) -> {
            test.assertTrue(entity instanceof ChestBlockEntity, path + "：不是箱子实体");
            var chest = (ChestBlockEntity) entity;
            test.assertTrue(BuiltInLootTables.SIMPLE_DUNGEON.equals(chest.getLootTable()),
                    path + "：战利品表丢了，现在是 " + chest.getLootTable());
            test.assertTrue(chest.getLootTableSeed() == 1209L, path + "：战利品种子丢了");
        });
        test.succeed();
    }

    @GameTest
    public void spawnerEntityIsKept(GameTestHelper test) {
        var level = test.getLevel();
        var state = Blocks.SPAWNER.defaultBlockState();
        var source = new SpawnerBlockEntity(BlockPos.ZERO, state);
        source.setEntityId(EntityTypes.ZOMBIE, RandomSource.create(1209L));
        var nbt = saved(level, source);
        each(test, state, nbt, (path, entity) -> {
            test.assertTrue(entity instanceof SpawnerBlockEntity, path + "：不是刷怪笼实体");
            var id = saved(level, entity).getCompoundOrEmpty("SpawnData").getCompoundOrEmpty("entity").getStringOr("id", "");
            test.assertTrue("minecraft:zombie".equals(id), path + "：刷怪笼刷的东西丢了，现在是「" + id + "」");
        });
        test.succeed();
    }

    @GameTest
    public void signTextIsKept(GameTestHelper test) {
        var level = test.getLevel();
        var state = Blocks.OAK_SIGN.defaultBlockState();
        // 改字会通知所在世界刷新这一格，没挂世界的告示牌会空指针：挂到用例自己的格子上，只拿它来写存档。
        var source = new SignBlockEntity(test.absolutePos(BlockPos.ZERO), state);
        source.setLevel(level);
        source.setText(new SignText().setMessage(0, Component.literal("清江渡")).setMessage(1, Component.literal("往东三里")), true);
        source.setText(new SignText().setMessage(0, Component.literal("背面")), false);
        var nbt = saved(level, source);
        each(test, state, nbt, (path, entity) -> {
            test.assertTrue(entity instanceof SignBlockEntity, path + "：不是告示牌实体");
            var sign = (SignBlockEntity) entity;
            test.assertTrue("清江渡".equals(sign.getFrontText().getMessage(0, false).getString())
                            && "往东三里".equals(sign.getFrontText().getMessage(1, false).getString()),
                    path + "：正面的字丢了");
            test.assertTrue("背面".equals(sign.getBackText().getMessage(0, false).getString()), path + "：背面的字丢了");
        });
        test.succeed();
    }

    /** 世界生成在区块里留的 DUMMY 待建条目（树上的蜂巢之类），被铺设的土压掉以后不再留在区块里。 */
    @GameTest
    public void worldgenDummyEntryIsClearedWhenPavedOver(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(1, 2, 1));
        var chunk = level.getChunkAt(pos);
        // 造出世界生成的样子：格子是蜂巢，实体还没建，只留一条 DUMMY 待建条目。
        level.setBlock(pos, Blocks.BEE_NEST.defaultBlockState(), Block.UPDATE_CLIENTS);
        chunk.removeBlockEntity(pos);
        var dummy = new CompoundTag();
        dummy.putString("id", "DUMMY");
        dummy.putInt("x", pos.getX());
        dummy.putInt("y", pos.getY());
        dummy.putInt("z", pos.getZ());
        chunk.setBlockEntityNbt(dummy);
        test.assertTrue(chunk.getBlockEntityNbtForSaving(pos, level.registryAccess()) != null, "测试前提不成立：待建条目没挂上");
        Paving.place(level, pos, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE
                | Block.UPDATE_SKIP_ON_PLACE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
        test.assertTrue(level.getBlockState(pos).is(Blocks.DIRT), "土没落下");
        test.assertTrue(chunk.getBlockEntityNbtForSaving(pos, level.registryAccess()) == null,
                "压掉蜂巢以后 DUMMY 待建条目还留在区块里");
        test.succeed();
    }
}
