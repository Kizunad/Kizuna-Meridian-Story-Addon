package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueService;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.gossip.GossipType;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;

public final class BlackInnGameTest {
    private static final int TIMEOUT = 900;
    private static final String ENV = "meridian_story_test:road_inn";
    private static final BlockPos REGION = new BlockPos(-21000, 0, 23000);
    private static final int SPACING = 256;
    private static final int GOOD = 0;
    private static final int BAD = 99;
    private static final int SETTLE = 40;
    private static final int COINS = 7;
    private static final int BREAD = 5;
    private static final int APPLES = 2;
    private static final int BEEF = 3;
    private static final double LETHAL = 10_000;
    /** 新用例单用一条道，和前面九条错开。 */
    private static final int FRESH_LANE = 9;
    private static final int STAFFED = 3;
    private static final double VISITOR_RANGE = 32;
    /** HumanoidVisitors 给来客打的标记（包内常量，这里照抄）；撤走往外走的人也还带着。 */
    private static final String VISITOR = "meridian_humanoid.visitor";
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper_cash");

    private interface Check {
        void run(InnScene scene);
    }

    // ---- 喝下这碗酒 ----

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void drinkBadStealsListedStacksAndReturnsThemOnce(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var thief = StoryPlayer.join(test, UUID.randomUUID());
        var id = owner.player().getUUID();
        var scene = new InnScene[1];
        var rejoined = new StoryPlayer[1];
        var cache = new long[1];
        var actor = new String[1];
        var listed = List.of(coins(COINS), new ItemStack(Items.BREAD, BREAD), new ItemStack(Items.APPLE, APPLES));
        ready(test, owner, 0, scene, thief).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            carry(s.player, new ItemStack(Items.IRON_SWORD), listed.get(0).copy(), listed.get(1).copy(),
                    listed.get(2).copy(), new ItemStack(Items.COOKED_BEEF, BEEF), token());
            test.assertTrue(s.meet(), "黄昏进前厅没有开场");
            // 店家、柴房里的旅人、角落里的客人人物志里各有条目，各穿专属皮肤。
            String keeperSkin = s.keeper().getAttached(StorySkins.SKIN);
            test.assertTrue("inn_keeper".equals(keeperSkin), "店家穿的是 " + keeperSkin);
            String travelerSkin = s.actor(s.current().getCastOrThrow(BlackInn.TRAVELER)).orElseThrow()
                    .getAttached(StorySkins.SKIN);
            String guestSkin = s.actor(s.current().getCastOrThrow(BlackInn.GUEST)).orElseThrow()
                    .getAttached(StorySkins.SKIN);
            test.assertTrue("inn_traveler".equals(travelerSkin) && "inn_guest".equals(guestSkin),
                    "客栈的旅人、客人皮肤不对：" + travelerSkin + " / " + guestSkin);
            var risk = s.current().getInn().getAtRiskList();
            test.assertTrue(risk.size() == listed.size() && risk.stream().noneMatch(sig -> sig.startsWith("0:")
                    || sig.startsWith("4:") || sig.startsWith("5:")), "可失清单不是一钱两食：" + risk);
            s.roll(BAD);
            test.assertTrue(s.choose(BlackInn.DRINK), "喝酒没受理");
            test.assertTrue(s.current().getStage().equals(BlackInn.ASLEEP), "坏签没有睡过去");
            var inventory = s.player.getInventory();
            test.assertTrue(inventory.getItem(0).is(Items.IRON_SWORD) && inventory.getItem(4).is(Items.COOKED_BEEF)
                    && inventory.getItem(5).has(DataComponents.CUSTOM_DATA), "偷走了清单以外的东西");
            test.assertTrue(listed.stream().allMatch(stack -> count(s.player, stack) == 0), "清单上的原栈还在身上");
            s.tick();
            test.assertTrue(TechniqueFabric.service().staggerRemainingMillis(id, TechniqueService.StaggerKind.HOLD) > 0,
                    "昏睡没有锁住输入");
        })).thenWaitUntil(() -> {
            scene[0].tick();
            test.assertTrue(scene[0].current().getStage().equals(BlackInn.TRAIL), "醒来没有车辙");
        }).thenExecute(() -> {
            cache[0] = scene[0].current().getInn().getCache();
            actor[0] = scene[0].current().getActor();
            test.assertTrue(cache[0] != 0 && RoadInns.get(scene[0].player.level()).cache(cache[0]).isPresent(),
                    "车辙终点没有登记");
            owner.close();
        }).thenExecuteAfter(SETTLE, () -> rejoined[0] = StoryPlayer.join(test, id))
                .thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(rejoined[0].player()).isPresent(), "等重登"))
                .thenExecute(() -> guard(test, () -> {
                    var back = new InnScene(rejoined[0].player(), scene[0]);
                    test.assertTrue(back.current().getInn().getCache() == cache[0], "重登后车辙换了地方");
                    var bundle = back.cacheAt(RoadInns.BUNDLE);
                    var other = new InnScene(thief.player(), scene[0]);
                    other.move(bundle.south());
                    other.use(bundle);
                    test.assertTrue(back.player.level().getBlockState(bundle).is(Blocks.WOOL.brown())
                            && listed.stream().allMatch(stack -> count(thief.player(), stack) == 0), "外人取走了赃包");
                    back.move(back.cacheAt(RoadInns.STAND));
                    back.use(bundle);
                    test.assertTrue(listed.stream().allMatch(stack -> count(back.player, stack) == stack.getCount()),
                            "寻回的不是原件原数");
                    test.assertTrue(back.closed(actor[0]).filter(done -> done.getEnding().equals("recovered"))
                            .isPresent(), "寻回后没有收场");
                    back.use(bundle);
                    test.assertTrue(listed.stream().allMatch(stack -> count(back.player, stack) == stack.getCount()),
                            "重复领取多发了");
                    rejoined[0].close();
                    thief.close();
                })).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void drinkGoodPresetCacheIsOwnersOnlyAndBarrelPaysNothing(GameTestHelper test) {
        drinkGood(test, 1, RoadInns.GREY);
    }

    private static void drinkGood(GameTestHelper test, int lane, RoadInns.Layout layout) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var other = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, lane, layout, scene, other).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            carry(s.player, coins(COINS), new ItemStack(Items.BREAD, BREAD));
            test.assertTrue(s.meet(), "没有开场：" + s.why());
            s.roll(GOOD);
            test.assertTrue(s.choose(BlackInn.DRINK), "喝酒没受理");
            var c = s.current();
            test.assertTrue(c.getStage().equals(BlackInn.TRAIL) && !c.getInn().getStolen(), "好签没有告知藏点");
            test.assertTrue(count(s.player, coins(COINS)) == COINS, "好签也拿走了钱");
            var stranger = new InnScene(other.player(), s);
            var bundle = s.cacheAt(RoadInns.BUNDLE);
            stranger.move(bundle.south());
            stranger.use(bundle);
            test.assertTrue(InnGoods.cacheGoods().stream().allMatch(stack -> count(other.player(), stack) == 0),
                    "外人领到了线索货");
            s.move(s.cacheAt(RoadInns.STAND));
            s.use(s.cacheAt(RoadInns.BARREL));
            test.assertTrue(s.current().getStage().equals(BlackInn.TRAIL)
                    && InnGoods.cacheGoods().stream().allMatch(stack -> count(s.player, stack) == 0), "空桶发了货");
            s.use(bundle);
            test.assertTrue(InnGoods.cacheGoods().stream().allMatch(stack -> count(s.player, stack) == stack.getCount()),
                    "没有领到预置实货");
            owner.close();
            other.close();
        })).thenSucceed();
    }

    // ---- 佯饮，伏桌装醉 ----

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void pretendWaitsForNightAndBackDoorNeedsWalking(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, 2, scene).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            test.assertTrue(s.meet(), "没有开场：" + s.why());
            test.assertTrue(s.choose(BlackInn.PRETEND), "装醉没受理");
            s.tick();
            test.assertTrue(s.current().getStage().equals(BlackInn.SLUMPED), "黄昏就来了持刀人");
            s.clock(BlackInn.LATE);
            s.tick();
            var c = s.current();
            test.assertTrue(c.getStage().equals(BlackInn.KNIFE) && c.getInn().getNightAt() > 0, "深夜没有持刀人");
            test.assertTrue(s.keeper().getMainHandItem().is(Items.IRON_SWORD), "店家没拿刀");
            test.assertTrue(s.choose(BlackInn.SLIP), "后门选项没受理");
            s.tick();
            test.assertTrue(s.current().getStage().equals(BlackInn.SLIPPING), "没走到后门就算离店");
            s.move(s.site.at(RoadInns.BACK_DOOR));
            s.tick();
            var closed = s.closed(c.getActor());
            test.assertTrue(closed.filter(done -> done.getEnding().equals("slipped")).isPresent(), "走到后门没有离店");
            s.clock(LastRequest.DUSK);
            owner.close();
        })).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void fightBackGoodOpensCellarPacksOnce(GameTestHelper test) {
        fightBackGood(test, 3, RoadInns.GREY);
    }

    private static void fightBackGood(GameTestHelper test, int lane, RoadInns.Layout layout) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var other = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, lane, layout, scene, other).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            night(test, s, GOOD);
            s.attack(s.keeper());
            var c = s.current();
            test.assertTrue(c.getStage().equals(BlackInn.CELLAR), "击退后没有开地窖");
            test.assertTrue(s.player.level().getBlockState(s.site.at(RoadInns.HATCH)).getValue(TrapDoorBlock.OPEN),
                    "地窖板没掀开");
            var stranger = new InnScene(other.player(), s);
            var first = s.site.at(RoadInns.PACKS.getFirst());
            stranger.use(first);
            test.assertTrue(InnGoods.packGoods(0).stream().allMatch(stack -> count(other.player(), stack) == 0),
                    "外人领了地窖包");
            for (int pack = 0; pack < InnGoods.PACKS; pack++) {
                var pos = s.site.at(RoadInns.PACKS.get(pack));
                s.move(pos.above());
                s.use(pos);
                s.use(pos);
                int index = pack;
                test.assertTrue(InnGoods.packGoods(index).stream()
                        .allMatch(stack -> count(s.player, stack) == stack.getCount()), "第 " + pack + " 包不是一份");
            }
            test.assertTrue(s.closed(c.getActor()).filter(done -> done.getEnding().equals("cellar_emptied"))
                    .isPresent(), "地窖取空后没有收场");
            s.clock(LastRequest.DUSK);
            owner.close();
            other.close();
        })).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void fightBackBadBringsOwnedStaffAndUnloadIsNotAWin(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        var staff = new String[2];
        var keeperId = new String[1];
        ready(test, owner, 4, scene).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            night(test, s, BAD);
            s.attack(s.keeper());
            var c = s.current();
            test.assertTrue(c.getStage().equals(BlackInn.BRAWL), "坏签没有伙计增援");
            keeperId[0] = c.getActor();
            staff[0] = c.getCastOrDefault(BlackInn.STAFF + 0, "");
            staff[1] = c.getCastOrDefault(BlackInn.STAFF + 1, "");
            for (var id : staff) {
                var mob = s.actor(id);
                test.assertTrue(mob.isPresent() && mob.get().entityTags().stream()
                        .anyMatch(tag -> tag.endsWith(s.player.getStringUUID())), "伙计没有本案归属");
            }
            // 伙计和店家整拨被卸载：过两刻再看，不能算打赢。
            List.of(c.getActor(), staff[0], staff[1]).forEach(id -> s.actor(id).ifPresent(mob -> mob.remove(
                    Entity.RemovalReason.UNLOADED_TO_CHUNK)));
        })).thenExecuteAfter(SETTLE, () -> guard(test, () -> {
            var s = scene[0];
            s.tick();
            test.assertTrue(s.current().getStage().equals(BlackInn.BRAWL)
                    && s.closed(keeperId[0]).isEmpty(), "卸载被当成打赢");
        })).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            var c = s.current();
            for (var id : List.of(keeperId[0], staff[0], staff[1])) {
                var mob = dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.arrive(s.player.level(),
                        s.site.at(RoadInns.SEAT).west(), UUID.fromString(id),
                        BlackInn.text("staff"), EntityTypes.VILLAGER).orElseThrow();
                BlackInn.cast(s.player, mob);
                var hit = new VanillaDamageFabric.DirectDamage(mob, mob.damageSources().genericKill(), "head", LETHAL);
                test.assertTrue(VanillaDamageFabric.damageDirect(hit).isPresent() && !mob.isAlive(),
                        "重绑后的演员没有被真实打倒");
            }
            s.tick();
            var closed = s.closed(keeperId[0]);
            var seen = new StringBuilder();
            for (var id : List.of(keeperId[0], staff[0], staff[1])) {
                seen.append(id, 0, 8).append('=').append(s.actor(id).map(mob -> String.valueOf(mob.getHealth()))
                        .orElse("缺")).append(' ');
            }
            test.assertTrue(closed.filter(done -> done.getEnding().equals("brawl_won")
                    && done.getInn().getFight().equals("won")).isPresent(), "实际打倒后没有记胜：" + seen
                    + "阶段 " + (closed.isPresent() ? closed.get().getEnding() : s.current().getStage())
                    + " 本人血 " + s.player.getHealth());
            s.clock(LastRequest.DUSK);
            owner.close();
        })).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void brawlRecordsEscapeWhenTheOwnerRunsOff(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, 5, scene).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            night(test, s, BAD);
            s.attack(s.keeper());
            var c = s.current();
            s.move(s.site.at(RoadInns.RUT_START).north(40));
            s.tick();
            test.assertTrue(s.closed(c.getActor()).filter(done -> done.getInn().getFight().equals("fled")).isPresent(),
                    "甩脱后没有记逃");
            s.clock(LastRequest.DUSK);
            owner.close();
        })).thenSucceed();
    }

    // ---- 掀桌，向店家发难 ----

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void overturnGoodFreesCaptiveWhoPaysFromHisPurse(GameTestHelper test) {
        overturnGood(test, 6, RoadInns.GREY);
    }

    private static void overturnGood(GameTestHelper test, int lane, RoadInns.Layout layout) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var other = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        int[] thanks = new int[1];
        var freed = new Mob[1];
        var outdoors = new boolean[1];
        ready(test, owner, lane, layout, scene, other).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            carry(s.player);
            test.assertTrue(s.meet(), "没有开场：" + s.why());
            s.roll(GOOD);
        })).thenWaitUntil(() -> {
            scene[0].tick();
            thanks[0] = scene[0].current().getInn().getThanks();
            test.assertTrue(thanks[0] > 0, "旅人背囊里的谢钱没有预留");
        }).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            var c = s.current();
            var stranger = new InnScene(other.player(), s);
            var keeper = s.keeper();
            stranger.attack(keeper);
            var level = s.player.level();
            var shot = EntityTypes.ARROW.create(level, EntitySpawnReason.COMMAND);
            shot.setOwner(other.player());
            keeper.hurtServer(level, level.damageSources().arrow(shot, other.player()), 1);
            var stray = EntityTypes.ARROW.create(level, EntitySpawnReason.COMMAND);
            keeper.hurtServer(level, level.damageSources().arrow(stray, null), 1);
            s.attack(s.actor(c.getCastOrThrow(BlackInn.GUEST)).orElseThrow());
            test.assertTrue(s.current().getStage().equals(MountainEncounters.OPEN),
                    "外人出手、外人的箭、无主的箭或打客人替本人掀了桌");
            s.attack(s.keeper());
            test.assertTrue(s.current().getStage().equals(BlackInn.CAPTIVE)
                    && s.current().getInn().getAttacker().equals(s.player.getStringUUID()), "本人出手没有记桌位出手者");
            var door = s.player.level().getBlockState(s.site.at(RoadInns.SHED_DOOR));
            test.assertTrue(door.getValue(DoorBlock.OPEN), "柴房门没开");
            var traveler = s.actor(c.getCastOrThrow(BlackInn.TRAVELER)).orElseThrow();
            s.move(s.site.at(RoadInns.CAPTIVE).west());
            s.talk(traveler);
            test.assertTrue(s.closed(c.getActor()).filter(done -> done.getInn().getRescued()).isPresent(),
                    "放出旅人后没有收场");
            test.assertTrue(copper(s.player) == thanks[0], "谢钱不是旅人预留的那些：" + copper(s.player));
            freed[0] = traveler;
            boolean clips = MobAnimationServer.hasAnimation(BoundTraveler.EXIT);
            test.assertTrue(BoundTraveler.loosing(traveler) == clips, "收场后没有先挣开绳子");
            test.assertTrue(BoundTraveler.roped(traveler) == clips, "刚松绑时手上的绳子不对");
            test.assertTrue(HumanoidVisitors.withdrawing(traveler) != clips, "还没站起来就走了，或没有剪辑时没走");
        })).thenWaitUntil(() -> test.assertTrue(HumanoidVisitors.withdrawing(freed[0]),
                "旅人挣开后一直没走")).thenExecute(() -> guard(test, () ->
            test.assertTrue(!BoundTraveler.roped(freed[0]) && freed[0].getPose() != Pose.SITTING,
                    "旅人走的时候还捆着、坐着"))).thenWaitUntil(() -> {
            // 玩家就站在他跟前：他得自己从柴房门走出去，不许在屋里就没了。三座新客栈的柴房等换模板时一并验。
            if (layout == RoadInns.GREY && !outdoors[0]) {
                outdoors[0] = freed[0].getX() < scene[0].site.at(RoadInns.SHED_DOOR).getX();
                if (!outdoors[0] && freed[0].isRemoved()) {
                    test.fail("旅人没出柴房门就没了，最后在 " + freed[0].position());
                }
                test.assertTrue(outdoors[0], "旅人还没走出柴房门，在 " + freed[0].position());
            }
        }).thenExecute(() -> guard(test, () -> {
            owner.close();
            other.close();
        })).thenSucceed();
    }

    /** 平和待机隔一阵就给商人播一段站姿：不能和坐姿同时在播，不然客户端上他是站着的。 */
    @GameTest(maxTicks = IDLE_WATCH + 300, environment = ENV)
    public void boundTravelerStaysSeatedUnderIdlePoses(GameTestHelper test) {
        if (!MobAnimationServer.hasAnimation(BoundTraveler.LOOP)) {
            test.succeed();
            return;
        }
        for (var x = 0; x < 3; x++) {
            for (var z = 0; z < 3; z++) {
                test.setBlock(new BlockPos(x, 1, z), net.minecraft.world.level.block.Blocks.STONE);
            }
        }
        var mob = test.spawn(EntityTypes.WANDERING_TRADER, new BlockPos(1, 2, 1));
        mob.addTag(VISITOR);
        mob.setNoAi(true /* noAi */);
        // 头几刻平和待机可能还抢一下；之后每刻都得只有坐姿那一段。走进来的先播坐下去，再接循环。
        test.startSequence().thenIdle(10).thenExecute(() ->
                test.assertTrue(idlePoses(mob) > 0, "平和待机没管他，这条没测到东西")).thenExecuteFor(BoundTraveler.ENTER_TICKS * 2, () -> BoundTraveler.keep(mob, true /* walkedIn */))
                .thenExecuteFor(IDLE_WATCH, () -> {
                    BoundTraveler.keep(mob, true /* walkedIn */);
                    test.assertTrue(idlePoses(mob) == 0, "站姿和坐姿同时在播");
                    test.assertTrue(MobAnimationServer.snapshot(mob).stream().anyMatch(request ->
                            request.getPlay().getAnimationId().equals(BoundTraveler.LOOP)), "没在播捆着坐的循环");
                }).thenExecute(mob::discard).thenSucceed();
    }

    /** 平和姿态最长摆 50 秒换一次，看够这么久。 */
    private static final int IDLE_WATCH = 1100;

    private static long idlePoses(Mob mob) {
        return MobAnimationServer.snapshot(mob).stream()
                .filter(request -> request.getPlay().getAnimationId().startsWith("calm_")).count();
    }

    /** 存档、卸载落在挣绳那两秒里：重新载入后接着走，绳子和记号都不留。 */
    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void travelerReloadedWhileLooseningStillLeaves(GameTestHelper test) {
        if (!MobAnimationServer.hasAnimation(BoundTraveler.EXIT)) {
            // 动作库里还没有这几段：没有挣绳这两秒，当场就走。
            test.succeed();
            return;
        }
        var level = test.getLevel();
        var before = test.spawn(EntityTypes.WANDERING_TRADER, new BlockPos(1, 2, 1));
        // 真旅人是访客走进来的：没有这个记号，生人仓不会替他撤。
        before.addTag(VISITOR);
        before.addTag(BoundTraveler.BOUND);
        before.setPose(Pose.SITTING);
        BoundTraveler.rope(before);
        BoundTraveler.leave(before, UUID.randomUUID());
        test.assertTrue(BoundTraveler.loosing(before) && BoundTraveler.roped(before), "没有先挣绳子");
        var output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
        before.saveWithoutId(output);
        before.discard();
        var back = new Mob[1];
        test.startSequence().thenIdle(2).thenExecute(() -> {
            test.assertTrue(!BoundTraveler.loosing(before), "卸载以后还记着他");
            var input = net.minecraft.world.level.storage.TagValueInput.create(
                    net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult());
            back[0] = (Mob) net.minecraft.world.entity.EntityType.create(before.getType(), input, level,
                    EntitySpawnReason.LOAD).orElseThrow();
            test.assertTrue(BoundTraveler.roped(back[0]), "绳子没进存档，这条没测到东西");
            level.addFreshEntity(back[0]);
        }).thenWaitUntil(() -> test.assertTrue(HumanoidVisitors.withdrawing(back[0]), "重新载入后没有接着走"))
                .thenExecute(() -> {
                    test.assertTrue(!BoundTraveler.roped(back[0]) && back[0].getPose() != Pose.SITTING
                            && back[0].entityTags().stream().noneMatch(tag -> tag.equals(BoundTraveler.BOUND)
                                    || tag.startsWith(BoundTraveler.LOOSED)), "走的时候还捆着，或记号没清");
                    back[0].discard();
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void overturnBadGossipsOnlyToActualWitnesses(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, 7, scene).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            var level = s.player.level();
            var inside = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            inside.setPos(Vec3.atBottomCenterOf(s.site.at(RoadInns.WITNESS).west(2)));
            inside.setNoAi(true /* noAi */);
            level.addFreshEntity(inside);
            var outside = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            outside.setPos(Vec3.atBottomCenterOf(s.site.at(RoadInns.CAPTIVE).east()));
            outside.setNoAi(true /* noAi */);
            level.addFreshEntity(outside);
            test.assertTrue(s.meet(), "没有开场：" + s.why());
            s.roll(BAD);
            var c = s.current();
            s.attack(s.keeper());
            var closed = s.closed(c.getActor());
            test.assertTrue(closed.filter(done -> done.getEnding().equals("innocent")
                    && done.getInn().getWitnessesList().contains(inside.getStringUUID())
                    && done.getInn().getWitnessesList().contains(c.getCastOrThrow(BlackInn.GUEST))
                    && !done.getInn().getWitnessesList().contains(outside.getStringUUID())).isPresent(),
                    "见证者名单不对：" + closed.map(done -> done.getInn().getWitnessesList()));
            test.assertTrue(inside.getGossips().getReputation(s.player.getUUID(),
                    type -> type == GossipType.MINOR_NEGATIVE) < 0, "在场村民没有负面闲话");
            test.assertTrue(outside.getGossips().getReputation(s.player.getUUID(),
                    type -> type == GossipType.MINOR_NEGATIVE) == 0, "院外的人也传了闲话");
            inside.discard();
            outside.discard();
            owner.close();
        })).thenSucceed();
    }

    // ---- 同店两人、离场与冷却 ----

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void oneTablePerInnLeavingEndsAndRestLastsSixDays(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var other = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, 8, scene, other).thenExecute(() -> guard(test, () -> {
            var s = scene[0];
            test.assertTrue(s.meet(), "没有开场：" + s.why());
            var c = s.current();
            var guest = new InnScene(other.player(), s);
            test.assertTrue(!guest.meet(), "同一家店开了第二桌");
            test.assertTrue(!guest.choose(BlackInn.PRETEND), "外人点了本人的选项");
            s.move(s.site.at(RoadInns.ENTRANCE_STEP).south(4));
            s.tick();
            test.assertTrue(s.closed(c.getActor()).filter(done -> done.getEnding().equals("left")).isPresent(),
                    "离开前厅没有收场");
            test.assertTrue(RoadInns.get(s.player.level()).inn(s.site.origin().asLong())
                    .filter(site -> site.caseId().isEmpty()).isPresent(), "收场后客栈仍被占着");
            s.move(s.site.at(RoadInns.SEAT));
            test.assertTrue(!s.meet(), "冷却未满又开了场");
            long now = s.view().facts().ticks();
            StoryRaidFixture.roadClock(s.player, now + BlackInn.REST);
            test.assertTrue(s.meet(), "六个在线日后没有重开");
            owner.close();
            other.close();
        })).thenSucceed();
    }

    // ---- 人位载好才开场 ----

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void opensOnlyOnceAllPostsAreLoadedAndLeavesNobodyBehind(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等身体"))
                .thenExecute(() -> guard(test, () -> {
                    // 远处刚盖好客栈、人刚传进前厅：柴房那一处在隔壁区块，还没跑实体（区块已载入，旧逻辑照样放人）。
                    // 这时不开场，也不在店里放半套人。
                    var s = scene[0] = new InnScene(owner.player(), REGION.east(FRESH_LANE * SPACING));
                    test.assertTrue(!s.loaded(), "人位区块已全在跑实体，测不到没载好的情形：" + s.posts());
                    test.assertTrue(!s.meet(), "人位区块还没跑实体就开了场：" + s.posts());
                    var road = s.view().progress().getRoadside();
                    test.assertTrue(!road.hasCurrent() && road.getCases() == 0, "没开场却记了案：" + road.getCases());
                    s.holdSite();
                }))
                .thenWaitUntil(BackgroundWait.until(test, () -> test.assertTrue(scene[0].loaded(),
                        "等客栈三处人位载入：" + scene[0].posts())))
                .thenExecute(() -> guard(test, () -> {
                    var s = scene[0];
                    test.assertTrue(visitors(s).isEmpty(), "没开场却在店里留了人：" + visitors(s));
                    test.assertTrue(s.meet(), "人位载好后没有开场");
                    test.assertTrue(visitors(s).size() == STAFFED, "开场没有站齐三人：" + visitors(s));
                    owner.close();
                }))
                .thenSucceed();
    }

    // ---- 逐人：登场没人看见、挨打照人物反应（任务书 V012-G 三） ----

    /** 逐人用例的道，和前面十条错开。 */
    private static final int CAST_LANE = 12;

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void castKeeperFightsBackWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE, s -> s.actor(s.current().getActor()), StoryReactions.FIGHTER, "黑店掌柜");
    }

    /** 坏签：掀桌以后证明店家清白，当场收场；他不站着挨打，离开柜台走远。 */
    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void castInnocentKeeperLeavesWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 4, s -> s.actor(s.current().getActor()), "黑店掌柜", BAD, (s, mob, done) -> {
            WalkInGround.keep(s.player.level(), s.site.origin());
            CastCheck.hitAndLeaves(test, s.player, mob, "清白的掌柜", 0.5, done);
        });
    }

    /** 同上，走着再挨一下：不再从容，跑起来。 */
    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void castInnocentKeeperRunsWhenStruckAgain(GameTestHelper test) {
        cast(test, CAST_LANE + 5, s -> s.actor(s.current().getActor()), "黑店掌柜", BAD, (s, mob, done) -> {
            WalkInGround.keep(s.player.level(), s.site.origin());
            CastCheck.hitLeavesThenFlees(test, s.player, mob, "清白的掌柜", 0.5, done);
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void castCaptiveTravelerOnlyBegsWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 1, s -> s.actor(s.current().getCastOrThrow(BlackInn.TRAVELER)),
                StoryReactions.HELPLESS, "柴房旅人");
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void castCornerGuestBegsThenFleesWhenStruck(GameTestHelper test) {
        cast(test, CAST_LANE + 2, s -> s.actor(s.current().getCastOrThrow(BlackInn.GUEST)),
                StoryReactions.PLEADER, "角落客人");
    }

    /** 看着柜台时掌柜不当面冒出来：从门外看不见处走进店、站到柜后，到了才递酒。 */
    @GameTest(maxTicks = 2 * TIMEOUT, environment = ENV)
    public void keeperWalksInWhenTheCounterIsWatched(GameTestHelper test) {
        CastCheck.watch();
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, CAST_LANE + 3, scene)
                .thenExecute(() -> WalkInGround.keep(scene[0].player.level(), scene[0].site.origin()))
                .thenIdle(SETTLE)
                .thenWaitUntil(() -> {
                    var s = scene[0];
                    s.faceCounter();
                    test.assertTrue(s.current().hasInn() || test.getTick() % SETTLE == 0 && s.enter(),
                            "看着柜台进前厅，一直没开场");
                })
                .thenExecute(() -> guard(test, () -> {
                    var s = scene[0];
                    test.assertTrue(!HumanoidVisitors.ready(s.keeper()), "柜台就在眼前，掌柜却没有走进来");
                    CastCheck.spawnedUnseen(test, s.keeper(), "黑店掌柜");
                    test.assertTrue(owner.offers().isEmpty(), "掌柜还没到柜后就递了酒");
                }))
                .thenWaitUntil(() -> {
                    scene[0].tick();
                    test.assertTrue(scene[0].actor(scene[0].current().getActor()).filter(HumanoidVisitors::ready)
                            .isPresent() && !owner.offers().isEmpty(), "等掌柜走到柜后递酒");
                })
                .thenExecute(() -> guard(test, () -> {
                    var s = scene[0];
                    test.assertTrue(s.keeper().blockPosition().equals(s.site.at(RoadInns.KEEPER)),
                            "掌柜没站到柜后：" + s.keeper().blockPosition());
                    owner.close();
                }))
                .thenSucceed();
    }

    @FunctionalInterface
    private interface Blow {
        void land(InnScene scene, Mob mob, Runnable done);
    }

    private static void cast(GameTestHelper test, int lane, java.util.function.Function<InnScene, java.util.Optional<Mob>> who,
                             String profile, String name) {
        // 固定好签：坏签打掌柜当场收场，走的是另一支（castInnocentKeeperLeavesWhenStruck）。
        cast(test, lane, who, name, GOOD, (s, mob, done) -> CastCheck.hit(test, s.player, mob, profile, name, done));
    }

    private static void cast(GameTestHelper test, int lane, java.util.function.Function<InnScene, java.util.Optional<Mob>> who,
                             String name, int roll, Blow blow) {
        CastCheck.watch();
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var scene = new InnScene[1];
        ready(test, owner, lane, scene)
                .thenExecute(() -> guard(test, () -> {
                    test.assertTrue(scene[0].meet(), "黄昏进前厅没有开场");
                    scene[0].roll(roll);
                }))
                .thenWaitUntil(() -> {
                    scene[0].tick();
                    // 人还在远处走来时场里查不到，查不到就接着等；抛 IllegalStateException 会把整个测试服带崩。
                    test.assertTrue(present(who, scene[0]).filter(HumanoidVisitors::ready).isPresent(), "等" + name + "到位");
                })
                .thenExecute(() -> guard(test, () -> {
                    var s = scene[0];
                    var mob = who.apply(s).orElseThrow();
                    CastCheck.spawnedUnseen(test, mob, name);
                    blow.land(s, mob, () -> {
                        owner.close();
                        test.succeed();
                    });
                }));
    }

    /** 场里还没登记这个角色（getCastOrThrow 抛 IllegalArgumentException）、或还查不到人时当作没到，不把测试服带崩。 */
    private static java.util.Optional<Mob> present(java.util.function.Function<InnScene, java.util.Optional<Mob>> who,
                                                   InnScene scene) {
        try {
            return who.apply(scene);
        } catch (IllegalArgumentException | IllegalStateException notYet) {
            return java.util.Optional.empty();
        }
    }

    // ---- Gemini 搭的三栋：各走一遍好签的三条主线结局（车辙藏货处、地窖包袱、掀桌放人） ----

    /** 三栋各占三条道，和主线、逐人用例的道错开。 */
    private static final int VARIANT_LANES = 20;

    private static RoadInns.Layout variant(String name) {
        return RoadInns.VARIANTS.stream().filter(layout -> layout.variant().equals(name)).findFirst().orElseThrow();
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void innADrinkGoodFindsCache(GameTestHelper test) {
        drinkGood(test, VARIANT_LANES, variant("a"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void innAFightBackGoodEmptiesCellar(GameTestHelper test) {
        fightBackGood(test, VARIANT_LANES + 1, variant("a"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void innAOverturnGoodFreesCaptive(GameTestHelper test) {
        overturnGood(test, VARIANT_LANES + 2, variant("a"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void innBDrinkGoodFindsCache(GameTestHelper test) {
        drinkGood(test, VARIANT_LANES + 3, variant("b"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void innBFightBackGoodEmptiesCellar(GameTestHelper test) {
        fightBackGood(test, VARIANT_LANES + 4, variant("b"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void innBOverturnGoodFreesCaptive(GameTestHelper test) {
        overturnGood(test, VARIANT_LANES + 5, variant("b"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void innCDrinkGoodFindsCache(GameTestHelper test) {
        drinkGood(test, VARIANT_LANES + 6, variant("c"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void innCFightBackGoodEmptiesCellar(GameTestHelper test) {
        fightBackGood(test, VARIANT_LANES + 7, variant("c"));
    }

    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void innCOverturnGoodFreesCaptive(GameTestHelper test) {
        overturnGood(test, VARIANT_LANES + 8, variant("c"));
    }

    /** 老档：存档里的店没有 variant 字段，读出来按旧灰模走；新放的店记着自己是哪一栋，存读一遍不丢。 */
    @GameTest(maxTicks = TIMEOUT, environment = ENV)
    public void siteRemembersVariantAndOldSavesAreGrey(GameTestHelper test) {
        var old = new CompoundTag();
        old.putIntArray("origin", new int[] {0, 0, 0});
        old.putInt("template_version", RoadInns.VERSION);
        old.putString("case", "");
        var codec = RoadInns.Site.CODEC;
        var ops = net.minecraft.nbt.NbtOps.INSTANCE;
        var oldSite = codec.parse(ops, old).getOrThrow();
        test.assertTrue(oldSite.variant().isEmpty() && oldSite.layout() == RoadInns.GREY
                && oldSite.at(RoadInns.TABLE).equals(RoadInns.TABLE), "老档的店没有按旧灰模走：" + oldSite);
        // 整份老存档：只有 inns，没有 caches、paving，店上也没有 variant；读得进，占案、再存再读后仍是灰模。
        var list = new net.minecraft.nbt.ListTag();
        list.add(old);
        var file = new CompoundTag();
        file.put("inns", list);
        var inns = RoadInns.CODEC.parse(ops, file).getOrThrow();
        inns.assign(inns.inn(BlockPos.ZERO.asLong()).orElseThrow(), "case");
        var kept = inns.reloaded().inn(BlockPos.ZERO.asLong()).orElseThrow();
        test.assertTrue(kept.layout() == RoadInns.GREY && kept.caseId().equals("case"), "老档占案再存后变了样：" + kept);
        test.assertTrue(inns.paving(new BlockPos(1, 2, 3)) == RoadInns.GREY, "老档没铺完的店没有按灰模接着铺");
        for (var layout : RoadInns.VARIANTS) {
            var site = new RoadInns.Site(BlockPos.ZERO, RoadInns.VERSION, "", layout.variant());
            var back = codec.parse(ops, codec.encodeStart(ops, site).getOrThrow()).getOrThrow();
            test.assertTrue(back.equals(site) && back.layout() == layout, "变体 " + layout.variant() + " 存读后丢了：" + back);
            test.assertTrue(test.getLevel().getStructureManager().get(layout.template()).isPresent(),
                    "变体 " + layout.variant() + " 的模板没打进包");
        }
        test.succeed();
    }

    // ---- 小工具 ----

    private static GameTestSequence ready(GameTestHelper test, StoryPlayer owner, int lane, InnScene[] scene,
                                          StoryPlayer... others) {
        return ready(test, owner, lane, RoadInns.GREY, scene, others);
    }

    private static GameTestSequence ready(GameTestHelper test, StoryPlayer owner, int lane, RoadInns.Layout layout,
                                          InnScene[] scene, StoryPlayer... others) {
        // 外人也要等身体就绪：身体没好时人体宿主会直接拦下出手和取物，测不到本仓的归属判断。
        return test.startSequence()
                .thenWaitUntil(() -> {
                    test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等身体");
                    for (var other : others) {
                        test.assertTrue(CrisisEncounters.current(other.player()).isPresent(), "等外人身体");
                    }
                })
                .thenExecute(() -> guard(test, () -> {
                    scene[0] = new InnScene(owner.player(), REGION.east(lane * SPACING), layout);
                    scene[0].holdSite();
                }))
                // 人位区块跑起实体之前正式逻辑不开场；远传进来的同一刻还没跑，等几刻再进门。
                .thenWaitUntil(BackgroundWait.until(test, () -> test.assertTrue(scene[0].loaded(),
                        "等客栈三处人位载入：" + scene[0].posts())));
    }

    /** 客栈一带的来客（含已撤走、正往外走的）。 */
    private static List<Villager> visitors(InnScene s) {
        var box = new AABB(s.site.origin()).inflate(VISITOR_RANGE);
        return s.player.level().getEntitiesOfClass(Villager.class, box,
                mob -> mob.entityTags().contains(VISITOR));
    }

    private static void night(GameTestHelper test, InnScene s, int roll) {
        test.assertTrue(s.meet(), "没有开场：" + s.why());
        s.roll(roll);
        test.assertTrue(s.choose(BlackInn.PRETEND), "装醉没受理");
        s.clock(BlackInn.LATE);
        s.tick();
        test.assertTrue(s.current().getStage().equals(BlackInn.KNIFE), "深夜没有持刀人");
    }

    private static void guard(GameTestHelper test, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException error) {
            test.fail(error.toString());
        }
    }

    private static void carry(ServerPlayer player, ItemStack... stacks) {
        var inventory = player.getInventory();
        inventory.clearContent();
        for (int slot = 0; slot < stacks.length; slot++) {
            inventory.setItem(slot, stacks[slot]);
        }
    }

    private static ItemStack coins(int count) {
        return new ItemStack(BuiltInRegistries.ITEM.getValue(COPPER), count);
    }

    private static ItemStack token() {
        var tag = new CompoundTag();
        tag.putString("inheritance", "road-inn-test");
        var stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    private static int count(ServerPlayer player, ItemStack sample) {
        int total = 0;
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            var stack = player.getInventory().getItem(slot);
            if (ItemStack.isSameItemSameComponents(stack, sample)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static int copper(ServerPlayer player) {
        return count(player, coins(1));
    }

    static CurrencyService money(ServerPlayer player) {
        return CurrencyService.get(player.level().getServer());
    }
}
