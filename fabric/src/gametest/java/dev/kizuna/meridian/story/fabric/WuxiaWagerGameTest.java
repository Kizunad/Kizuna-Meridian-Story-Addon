package dev.kizuna.meridian.story.fabric;

import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.labels;
import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.replied;
import static dev.kizuna.meridian.story.fabric.WuxiaRiverGameTest.fei;
import static dev.kizuna.meridian.story.fabric.WuxiaRiverGameTest.trail;

import dev.kizuna.meridian.forge.divine.DivineArm;
import dev.kizuna.meridian.story.fabric.WuxiaGameTest.Visit;
import dev.kizuna.meridian.story.server.WagerRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import dev.kizuna.playeranimation.mobs.MobClipIndex;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/**
 * 赌剑：坐满三天榜首，费听潮当面提一回，剑对席位。不接就不再提，自己找他还能赌；赢了剑归本人、他换铁剑、场边立灯；
 * 输了席位归他，从约战打起；走开算输，被人搅了作废。坠星全服一把：各用例自成一批，收尾把它放回没出世。
 */
public final class WuxiaWagerGameTest {
    private static final int LIMIT = 2400;
    private static final int LONG = 4800;
    /** 他在场时每秒照看一回手里的剑：等过几回。 */
    private static final int ATTENDED = 60;
    private static final int LANE = 10;
    private static final String P = WuxiaRoad.PREFIX;
    private static final String ENVIRONMENT = "meridian_story_test:wager_";

    private static final String LAY = "gesture_fei_tingchao_lay_sword";
    private static final String GIVE = "gesture_fei_tingchao_yield_sword";
    /** 收手势那一刻前后差的几刻。 */
    private static final int SPARE = 3;

    /** 坠星在这个世界里已经记过出世：两条赢剑的用例谁先跑谁验，先后不定。 */
    private static boolean emerged;

    private static boolean recorded(Visit v) {
        return Timeline.deedsOf(v.person.player().level().getServer(), v.id).stream()
                .anyMatch(deed -> deed.getType().equals("meridian_timeline:find_emerged"));
    }

    private static Item star() {
        return StoryDivine.carried(StoryDivine.FALLING_STAR).getItem();
    }

    /** 他身上还挂着的手势剪辑：这些停在末帧，没人收就一直挂着。 */
    static List<String> gestures(LivingEntity actor) {
        return MobAnimationServer.snapshot(actor).stream().map(request -> request.getPlay().getAnimationId())
                .filter(clip -> clip.startsWith("gesture_")).toList();
    }

    /** 坐上榜首，走近练武场等他到场；不进他开口的圈。 */
    private static GameTestSequence seated(Visit v, int lane) {
        return WuxiaRiverGameTest.arrive(v, LANE + lane).thenExecute(() -> {
            var level = v.person.player().level();
            StoryDivine.forget(level.getServer(), StoryDivine.FALLING_STAR);
            RiverLanterns.clear(level);
            v.meet(Path.SWORD);
            WuxiaFerryGameTest.seat(v, WuxiaRules.FIRST_SEAT);
            v.scene.move(WuxiaRiverGameTest.center(v).east(9));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(WuxiaRiverGameTest.master(v).isPresent(),
                        "走近练武场他没到场")))
                .thenExecute(() -> v.expect(fei(v).getMainHandItem().is(star()), "没人赢走以前他佩的不是坠星"));
    }

    /** 走到跟前，等他自己开口，拿到选项。 */
    private static GameTestSequence raised(Visit v, int lane) {
        return raise(seated(v, lane), v);
    }

    private static GameTestSequence raise(GameTestSequence sequence, Visit v) {
        return sequence.thenExecute(() -> {
            v.scene.move(fei(v).blockPosition().east(3));
            v.person.player().lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    fei(v).getEyePosition());
        }).thenWaitUntil(() -> v.expect(v.journey().getWager().getRaised(), "坐满了日子走到跟前，他没提赌剑"))
                .thenExecute(() -> {
                    v.expect(WuxiaHallGameTest.spoke(v, fei(v), "river.wager.terms").isPresent()
                            && replied(v.person, "terms.river_wager"), "提赌剑没说条件");
                    v.expect(gestures(fei(v)).equals(List.of(LAY)), "提赌剑没横剑 " + gestures(fei(v)));
                    v.expect(labels(v.latest()).equals(List.of(P + "river_wager", P + "later")),
                            "赌剑的选项 " + labels(v.latest()));
                });
    }

    private static GameTestSequence accepted(Visit v, int lane) {
        return accept(raised(v, lane), v);
    }

    private static GameTestSequence accept(GameTestSequence sequence, Visit v) {
        return sequence.thenExecute(() -> {
            v.person.choose(v.latest(), 0);
            v.expect(replied(v.person, "river.wager.agreed") && StoryChat.wuxia.river.active(v.id), "应下以后没开场");
            v.expect(gestures(fei(v)).isEmpty(), "开了场他还横着剑 " + gestures(fei(v)));
            v.expect(fei(v).getHealth() >= fei(v).getMaxHealth() * 0.99F, "他不是满血上场 " + fei(v).getHealth());
        });
    }

    private static void close(GameTestSequence sequence, Visit v) {
        close(sequence, v, List.of());
    }

    /** 收干净场子再判 faults：没过的用例不收尾，人和剑留在场上会连累后面的用例。 */
    private static void close(GameTestSequence sequence, Visit v, List<String> faults) {
        sequence.thenExecute(() -> {
            var level = v.person.player().level();
            v.person.player().getInventory().clearContent();
            StoryDivine.forget(level.getServer(), StoryDivine.FALLING_STAR);
            RiverLanterns.clear(level);
            WuxiaRiverGameTest.dismiss(v);
        }).thenExecuteAfter(2, v.person::close)
                .thenExecute(() -> v.expect(faults.isEmpty(), String.join("；", faults))).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = ENVIRONMENT + "decline")
    public void decliningOnceEndsHisAsking(GameTestHelper test) {
        // 负对照在前：刚坐上榜首那天他不提，直接约也不开。坐满以后提一回；不接，站在跟前再久也不提第二回，
        // 席位、剑都不动；自己找他说话，还是拿得到选项。
        var v = new Visit(test);
        int[] spoken = new int[1];
        close(seated(v, 0).thenExecute(() -> {
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> {
                var ladder = journey.getLadder().toBuilder();
                int top = ladder.getClimbsCount() - 1;
                ladder.setClimbs(top, ladder.getClimbs(top).toBuilder().setDay(day));
                return Optional.of(journey.toBuilder().setLadder(ladder).build());
            });
            v.scene.move(fei(v).blockPosition().east(3));
        }).thenExecuteAfter(60, () -> {
            v.expect(!v.journey().getWager().getRaised(), "刚坐上榜首那天他就提了赌剑");
            v.expect(StoryChat.wuxia.river.wager(v.person.player(), fei(v)).equals(Optional.of("river.wager.closed")),
                    "没坐满日子也开了赌局");
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> {
                var ladder = journey.getLadder().toBuilder();
                int top = ladder.getClimbsCount() - 1;
                ladder.setClimbs(top, ladder.getClimbs(top).toBuilder().setDay(day - WagerRules.SETTLED_DAYS));
                return Optional.of(journey.toBuilder().setLadder(ladder).build());
            });
        }).thenWaitUntil(() -> v.expect(v.journey().getWager().getRaised(), "坐满三天他没提赌剑"))
                .thenExecute(() -> v.expect(gestures(fei(v)).equals(List.of(LAY)), "提赌剑没横剑"))
                .thenExecuteAfter(MobClipIndex.ticks(LAY).orElseThrow() + SPARE, () -> v.expect(
                        gestures(fei(v)).isEmpty(), "横剑做完了还停在末帧 " + gestures(fei(v))))
                .thenExecute(() -> {
                    v.person.choose(v.latest(), 1);
                    spoken[0] = v.person.offers(WuxiaRoad.ACTION).size();
                }).thenExecuteAfter(100, () -> {
                    v.expect(v.person.offers(WuxiaRoad.ACTION).size() == spoken[0], "不接以后他又提了一回");
                    v.expect(v.journey().getSeat() == WuxiaRules.FIRST_SEAT && !StoryChat.wuxia.river.active(v.id)
                            && fei(v).getMainHandItem().is(star()), "不接也动了席位或剑");
                    WuxiaRiverGameTest.talk(v);
                    v.expect(WuxiaHallGameTest.spoke(v, fei(v), "river.wager.again").isPresent()
                            && labels(v.latest()).contains(P + "river_wager"), "自己找他却赌不成 " + labels(v.latest()));
                }), v);
    }

    /** 每刻贴上去砍他，自己的血随时补满，到分出胜负。 */
    private static GameTestSequence fight(GameTestSequence sequence, Visit v) {
        return sequence.thenExecute(() -> {
            v.person.player().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.NETHERITE_SWORD));
            // 这里要的是本人赢下来以后的事。他偶尔一剑正中要害，血还满着也算本人输（云端 676、733 各一回），所以不让他伤到。
            v.person.player().addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 4));
        }).thenWaitUntil(() -> {
                    var player = v.person.player();
                    if (StoryChat.wuxia.river.active(v.id)) {
                        // 光补血救不回打残的手，砍到后来没了力气：伤全养好。
                        if (player.getHealth() < player.getMaxHealth()) {
                            new StoryBodies().mend(player, "meridian_story_test:mend");
                        }
                        v.scene.move(fei(v).blockPosition().east());
                        // 测试连接不推玩家的刻，挥击冷却不走：自己推一刻。
                        player.doTick();
                        if (player.getAttackStrengthScale(0) >= 1) {
                            WuxiaRiverGameTest.hit(v);
                        }
                    }
                    v.expect(!StoryChat.wuxia.river.active(v.id), "没分出胜负：血 " + fei(v).getHealth() + "，" + trail(v));
                });
    }

    /** 三场里他至少赢这么多场、每场至少打中这么多下（orch 12-28）。 */
    private static final int BOUTS = 3;
    private static final int HIS_WINS = 2;
    private static final int HIS_HITS = 4;
    /** 出剑够得着的远近；离得更远就跟上去。 */
    private static final double SWORD_REACH = 2.6;
    /** 会躲的人退开这么远。 */
    private static final int BACK_OFF = 5;
    /** 报错里留多少字的「数到」。 */
    private static final int SEEN_KEPT = 600;

    /** 无甲、拿钻石剑的人，伤不补。 */
    private static void bare(Visit v) {
        var player = v.person.player();
        new StoryBodies().mend(player, "meridian_story_test:mend");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_SWORD));
    }

    /** 从他身边往场地中心那一侧走 blocks 格：总贴同一边的话两人会一路漂到钟边，横扫带到看热闹的人，这一场就被搅了。 */
    private static net.minecraft.core.BlockPos inward(Visit v, int blocks) {
        var at = fei(v).blockPosition();
        var in = WuxiaRiverGameTest.center(v).subtract(at);
        return Math.abs(in.getX()) > Math.abs(in.getZ()) ? at.east(in.getX() > 0 ? blocks : -blocks)
                : at.south(in.getZ() > 0 ? blocks : -blocks);
    }

    /** 冷却一满就砍，他走开就跟上去。 */
    private static void press(Visit v) {
        var player = v.person.player();
        // 假玩家没有客户端替他落地：两人差出一格高低也重新站过，不然他悬在半空，算成躲在高处。
        if (player.distanceTo(fei(v)) > SWORD_REACH || Math.abs(player.getY() - fei(v).getY()) >= 1) {
            v.scene.move(inward(v, 1));
        }
        player.doTick();
        if (player.getAttackStrengthScale(0) >= 1) {
            // 这处场子挨着钟边看热闹的人，横扫会带到他们、把这一场搅了：离地的一剑只劈他一个。
            player.setOnGround(false /* onGround */);
            WuxiaRiverGameTest.hit(v);
        }
    }

    /** 被数成「躲着」的那几刻，两人各站在哪、路寻到哪：没分胜负时照这个查。 */
    private static void watch(Visit v, StringBuilder seen) {
        var mob = fei(v);
        var player = v.person.player();
        int hiding = dev.kizuna.meridian.humanoid.fabric.HumanoidReach.evaded(mob, player);
        if (hiding == 1 || hiding > 0 && hiding % 60 == 0) {
            var path = mob.getNavigation().createPath(player, 0);
            seen.append("数到").append(hiding).append(" 他").append(mob.position()).append(mob.onGround() ? "着地" : "悬空")
                    .append(" 本人").append(player.position()).append(" 看得见").append(mob.hasLineOfSight(player))
                    .append(" 路").append(path == null || path.getEndNode() == null ? "无"
                            : path.getEndNode().asBlockPos().toShortString() + path.canReach()).append("；");
        }
    }

    /** 收场前的最后几句：报错只留得下一千字，写在前头才看得到为什么收的。 */
    private static String ending(String trail) {
        return ending(trail, 200);
    }

    private static String ending(String text, int kept) {
        return text.substring(Math.max(0, text.length() - kept));
    }

    private static int count(String trail, String what) {
        return trail.split(what, -1).length - 1;
    }

    /** 昨天那一场翻篇：榜首还是本人、坐满了日子、剑还在他腰上，场子上重新开一场。 */
    private static void rematch(Visit v) {
        var player = v.person.player();
        // 上一场赢到手的那把先收走，不然账会跟着剑记回他名下。
        player.getInventory().clearContent();
        StoryDivine.forget(player.level().getServer(), StoryDivine.FALLING_STAR);
        StoryChat.wuxia.records.change(player, (journey, day) -> {
            var rested = journey.toBuilder().setWager(journey.getWager().toBuilder().setDay(day - 1)).build();
            return Optional.of(rested.getSeat() == WuxiaRules.FIRST_SEAT ? rested
                    : WuxiaRules.finish(rested, Master.FEI_TINGCHAO, Outcome.WON, day - WagerRules.SETTLED_DAYS));
        });
        bare(v);
        v.scene.move(WuxiaRiverGameTest.center(v).east(2));
        var refusal = StoryChat.wuxia.river.wager(player, fei(v));
        v.expect(refusal.isEmpty(), "再赌没开成 " + refusal);
    }

    @GameTest(maxTicks = 3 * LONG, environment = ENVIRONMENT + "press")
    public void standingAndSwingingLosesTheSword(GameTestHelper test) {
        // 站在跟前、冷却一满就砍、一步不躲的人：连打三场，他至少赢两场，每一场都打中好几下。
        var v = new Visit(test);
        var ends = new java.util.ArrayList<String>();
        var faults = new java.util.ArrayList<String>();
        var sequence = accepted(v, 5).thenExecute(() -> {
            StoryNotables.overlookRest(v.id);
            bare(v);
        });
        for (int bout = 1; bout <= BOUTS; bout++) {
            int nth = bout;
            var seen = new StringBuilder();
            sequence = (bout == 1 ? sequence : sequence.thenExecuteAfter(ATTENDED * 2, () -> rematch(v)))
                    .thenWaitUntil(() -> {
                        if (StoryChat.wuxia.river.active(v.id)) {
                            press(v);
                            watch(v, seen);
                        }
                        v.expect(!StoryChat.wuxia.river.active(v.id), "没分出胜负：血 " + fei(v).getHealth() + "，"
                                + trail(v));
                    }).thenExecute(() -> {
                        String trail = trail(v);
                        ends.add(trail.contains("本人认输") ? "他赢" : trail.contains("他认输") ? "本人赢" : "没分胜负");
                        // 剑赢走过一回，出世就记在他名下了，别的用例不再查。
                        emerged |= trail.contains("他认输");
                        if (ends.getLast().equals("没分胜负")) {
                            faults.add("第" + nth + "场没分胜负，" + ending(seen.toString(), SEEN_KEPT) + "收场："
                                    + ending(trail) + "：" + trail);
                        }
                        System.out.println("[赌剑] 本人剩 " + v.person.player().getHealth());
                        System.out.println("[赌剑] 第" + nth + "场 " + ends.getLast() + "，他打实 " + count(trail, "他打实")
                                + "，打中他 " + count(trail, "打中他") + "，他剩 " + fei(v).getHealth() + "/"
                                + fei(v).getMaxHealth() + "：" + trail);
                        if (count(trail, "他打实") < HIS_HITS) {
                            faults.add("第" + nth + "场他只打中 " + count(trail, "他打实") + " 下：" + trail);
                        }
                    });
        }
        // 等交剑那段递完，剑才收得回来。
        close(sequence.thenIdle(ATTENDED * 2).thenExecute(() -> {
            StoryNotables.regardRest(v.id);
            if (ends.stream().filter("他赢"::equals).count() < HIS_WINS) {
                faults.add("站着硬砍也赢得走剑 " + ends);
            }
        }), v, faults);
    }

    @GameTest(maxTicks = 2 * LONG, environment = ENVIRONMENT + "evade")
    public void steppingBackFromTheRiposteStillWins(GameTestHelper test) {
        // 他一错步、一出式就退开，等这一剑过去再上去砍：不补血，照样赢得了。
        var v = new Visit(test);
        var faults = new java.util.ArrayList<String>();
        close(accepted(v, 6).thenExecute(() -> bare(v)).thenWaitUntil(() -> {
            if (StoryChat.wuxia.river.active(v.id)) {
                if (StoryChat.wuxia.river.slipping(v.id) || StoryChat.wuxia.river.casting(v.id).isPresent()) {
                    // 往场地中心那一边退，不出场子。
                    if (v.person.player().distanceTo(fei(v)) < BACK_OFF - 1) {
                        v.scene.move(inward(v, BACK_OFF));
                    }
                    v.person.player().doTick();
                } else {
                    press(v);
                }
            }
            v.expect(!StoryChat.wuxia.river.active(v.id), "没分出胜负：血 " + fei(v).getHealth() + "，" + trail(v));
        }).thenExecute(() -> {
            System.out.println("[赌剑] 会躲的，本人剩 " + v.person.player().getHealth() + "：" + trail(v));
            emerged |= trail(v).contains("他认输");
            if (!trail(v).contains("他认输")) {
                faults.add("会躲也赢不了 " + trail(v));
            }
        }).thenIdle(ATTENDED * 2), v, faults);
    }

    /** 他不在了（本来打不死，管理员清掉也算），走开几步背过身，等他再到场。 */
    private static GameTestSequence replaced(GameTestSequence sequence, Visit v) {
        return sequence.thenExecute(() -> {
            fei(v).discard();
            var away = WuxiaRiverGameTest.center(v).east(9);
            v.scene.move(away);
            v.person.player().lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    v.person.player().getEyePosition().add(9, 0, 0));
        }).thenWaitUntil(BackgroundWait.until(v.test, () -> v.expect(WuxiaRiverGameTest.master(v).isPresent(),
                "他没再到场")));
    }

    @GameTest(maxTicks = 2 * LONG, environment = ENVIRONMENT + "once")
    public void neverASecondStarInTheWorld(GameTestHelper test) {
        // 能多出一把的路子依次走一遍，每刻数一回：断手后他在场时一直补佩、存盘重载、人没了再到场、断着手打完、
        // 递到一半重载、剑归了人再到场。
        var v = new Visit(test);
        var level = test.getLevel().getServer().overworld();
        HandBreaks.onlyOne(test, level, star());
        var before = seated(v, 7).thenWaitUntil(() -> v.expect(HandBreaks.strike(test, fei(v)), "费听潮的手还没断"))
                .thenExecuteAfter(ATTENDED, () -> HandBreaks.reload(level, fei(v))).thenIdle(ATTENDED);
        var again = replaced(before, v).thenExecute(() -> v.expect(fei(v).getMainHandItem().is(star()),
                "没人赢走，再到场的他佩的不是坠星"));
        var won = fight(accept(raise(again, v), v), v).thenExecuteAfter(SPARE, () -> {
            v.expect(StoryHandover.busy(fei(v)), "没在递剑，测不到递到一半 " + trail(v));
            HandBreaks.reload(level, fei(v));
            v.expect(fei(v).getMainHandItem().is(Items.IRON_SWORD), "剑已经归了人，载入的他还佩着坠星");
        }).thenExecuteAfter(ATTENDED, () -> {
            v.expect(StoryDivine.bears(v.person.player(), StoryDivine.FALLING_STAR), "递到一半重载，剑没了");
            v.expect(emerged || recorded(v), "时间线没记出世");
            emerged = true;
        });
        close(replaced(won, v).thenExecuteAfter(ATTENDED, () -> v.expect(fei(v).getMainHandItem().is(Items.IRON_SWORD)
                && HandBreaks.census(level, star()) == 1, "剑归了人，数目不是一把 " + HandBreaks.census(level, star()))), v);
    }

    @GameTest(maxTicks = LONG, environment = ENVIRONMENT + "win")
    public void winningTakesTheSwordOnce(GameTestHelper test) {
        // 真打：每刻贴上去砍他，自己的血随时补满。他掉到认输的线收场，坠星带着编号到手，他换铁剑，场边立起两盏歪灯，
        // 过三天扶正；这一把再也领不出第二回，时间线记下出世。
        // 出世一件只记一次，整个世界的账：这一把在别的用例里先出过世，时间线就不再记到他名下。
        var v = new Visit(test);
        boolean[] known = new boolean[1];
        close(fight(accepted(v, 1).thenExecute(() -> known[0] = emerged), v).thenExecute(() -> {
                    var player = v.person.player();
                    v.expect(trail(v).contains("他认输") && fei(v).isAlive(), "不是他认输收的场 " + trail(v));
                    v.expect(fei(v).getMainHandItem().is(star()) && !StoryDivine.bears(player,
                            StoryDivine.FALLING_STAR), "还没松手，剑就换了手");
                }).thenExecuteAfter(WuxiaRiver.YIELD_RELEASE + 2, () -> {
                    var player = v.person.player();
                    var server = player.level().getServer();
                    v.expect(StoryDivine.bears(player, StoryDivine.FALLING_STAR), "赢了没拿到坠星");
                    var sword = player.getInventory().getNonEquipmentItems().stream()
                            .filter(stack -> stack.is(star())).toList();
                    v.expect(sword.size() == 1 && sword.getFirst().get(DivineArm.TYPE).model()
                            .equals(StoryDivine.FALLING_STAR) && sword.getFirst().has(DataComponents.WEAPON),
                            "坠星没带编号，或者当不了兵器 " + sword);
                    v.expect(HandBreaks.dropped(fei(v), star()) == 0, "打的时候掉出了另一把坠星");
                    v.expect(fei(v).getMainHandItem().isEmpty() && gestures(fei(v)).equals(List.of(GIVE)),
                            "松了手，后半段他手里不是空的 " + fei(v).getMainHandItem() + gestures(fei(v)));
                    v.expect(v.journey().getSeat() == WuxiaRules.FIRST_SEAT, "赢了反而动了席位");
                    v.expect(StoryDivine.holder(server, StoryDivine.FALLING_STAR).equals(Optional.of(v.id))
                            && StoryDivine.claim(player, StoryDivine.FALLING_STAR, StoryNotables.FEI_TINGCHAO).isEmpty(), "坠星还能领第二把");
                    v.expect(known[0] || recorded(v), "时间线没记出世");
                    emerged = true;
                    v.expect(StoryChat.wuxia.river.wager(player, fei(v)).isPresent(), "剑没了还能赌");
                }).thenExecuteAfter(MobClipIndex.ticks(GIVE).orElseThrow() - WuxiaRiver.YIELD_RELEASE + SPARE, () -> {
                    v.expect(gestures(fei(v)).isEmpty(), "交完剑还停在末帧 " + gestures(fei(v)));
                    v.expect(fei(v).getMainHandItem().is(Items.IRON_SWORD), "输了以后他没换铁剑 "
                            + fei(v).getMainHandItem());
                }).thenWaitUntil(() -> v.expect(HandBreaks.strike(test, fei(v)), "费听潮的手还没断"))
                .thenExecuteAfter(SPARE, () -> v.expect(HandBreaks.broken(fei(v)) && fei(v).getMainHandItem()
                        .is(Items.IRON_SWORD) && HandBreaks.dropped(fei(v), Items.IRON_SWORD) == 0,
                        "补给他的铁剑打得掉，能刷"))
                .thenWaitUntil(() -> v.expect(RiverLanterns.lamps(v.person.player().level()).size() == 2,
                        "场边没立起两盏灯"))
                .thenExecute(() -> {
                    var level = v.person.player().level();
                    for (var lamp : RiverLanterns.lamps(level)) {
                        v.expect(level.getBlockState(lamp).is(Blocks.LIGHT), "头几天的灯不是歪的 " + lamp);
                    }
                    RiverLanterns.age(level, 3 * WuxiaRules.DAY);
                }).thenWaitUntil(() -> v.expect(RiverLanterns.straight(v.person.player().level())
                        && RiverLanterns.lamps(v.person.player().level()).stream().allMatch(lamp ->
                        v.person.player().level().getBlockState(lamp).is(Blocks.LANTERN)), "过了三天灯没扶正")), v);
    }

    @GameTest(maxTicks = LIMIT, environment = ENVIRONMENT + "lose")
    public void losingReturnsTheSeatAndTheClimbStartsOver(GameTestHelper test) {
        // 站着不还手：他打到本人掉到认输的线收场，人没死。席位退回第二、榜首那一笔撤掉、剑还在他身上；同日约不了，
        // 隔日照平常的约战从第一场打起；重新坐上榜首、坐满日子，又能赌。
        var v = new Visit(test);
        close(accepted(v, 2).thenWaitUntil(() -> v.expect(!StoryChat.wuxia.river.active(v.id),
                "没分出胜负：血 " + v.person.player().getHealth() + "，" + trail(v)))
                .thenExecute(() -> {
                    var player = v.person.player();
                    v.expect(trail(v).contains("本人认输") && player.isAlive(), "不是本人认输收的场 " + trail(v));
                    v.expect(v.journey().getSeat() == WuxiaRules.SECOND_SEAT, "输了席位没归他");
                    v.expect(WuxiaRiverGameTest.climbs(v.journey()).equals(List.of(5, 4, 3, 2)),
                            "席次存档 " + WuxiaRiverGameTest.climbs(v.journey()));
                    v.expect(fei(v).getMainHandItem().is(star()) && !StoryDivine.bears(player,
                            StoryDivine.FALLING_STAR), "输了剑却没留在他身上");
                    v.expect(StoryChat.wuxia.river.open(player, fei(v)).equals(Optional.of("river.tomorrow")),
                            "同日又能约他");
                    StoryChat.wuxia.records.change(player, (journey, day) -> Optional.of(journey.toBuilder()
                            .putMatches(Master.FEI_TINGCHAO.key, journey.getMatchesOrThrow(Master.FEI_TINGCHAO.key)
                                    .toBuilder().setDay(day - 1).build())
                            .setWager(journey.getWager().toBuilder().setDay(day - 1)).build()));
                    v.expect(new StoryBodies().mend(player, "meridian_story_test:mend"), "伤没养好 " + player.getHealth());
                    v.scene.move(WuxiaRiverGameTest.center(v).east(2));
                    var refusal = StoryChat.wuxia.river.open(player, fei(v));
                    v.expect(refusal.isEmpty() && StoryChat.wuxia.river.round(v.id).equals(
                            Optional.of(WuxiaRiver.SEEN)), "隔日不能从头约 " + refusal);
                    StoryChat.wuxia.river.leave(player);
                    StoryChat.wuxia.records.change(player, (journey, day) -> {
                        var won = WuxiaRules.finish(journey, Master.FEI_TINGCHAO, Outcome.WON,
                                day - WagerRules.SETTLED_DAYS);
                        v.expect(WagerRules.ready(won, day), "重新坐满日子却不能再赌");
                        return Optional.of(won);
                    });
                    var again = StoryChat.wuxia.river.wager(player, fei(v));
                    v.expect(again.isEmpty(), "重新坐满日子没开成赌局 " + again + "，血 " + player.getHealth());
                    v.expect(fei(v).getHealth() >= fei(v).getMaxHealth() * 0.99F, "再赌时他带着旧伤 " + fei(v).getHealth());
                    StoryChat.wuxia.river.leave(player);
                }), v);
    }

    @GameTest(maxTicks = LIMIT, environment = ENVIRONMENT + "leave")
    public void walkingOffTheGroundYields(GameTestHelper test) {
        var v = new Visit(test);
        close(accepted(v, 3).thenExecute(() -> v.scene.move(WuxiaRiverGameTest.center(v)
                        .north(WuxiaRiver.ARENA + 4)))
                .thenWaitUntil(() -> v.expect(!StoryChat.wuxia.river.active(v.id), "走出场子没收场"))
                .thenExecute(() -> v.expect(v.journey().getSeat() == WuxiaRules.SECOND_SEAT
                        && fei(v).getMainHandItem().is(star()), "走出场子没算认输")), v);
    }

    @GameTest(maxTicks = LIMIT, environment = ENVIRONMENT + "meddle")
    public void anOutsidersBlowVoidsTheWager(GameTestHelper test) {
        // 场外来的一下打在他身上：作废，席位、剑都不动，今天不再赌。
        var v = new Visit(test);
        close(accepted(v, 4).thenExecute(() -> {
            var level = v.person.player().level();
            // 场上两人的剑带不到钟边看热闹的人。
            var witness = v.scene.actor(Contact.WITNESS);
            float whole = witness.getHealth();
            witness.hurtServer(level, level.damageSources().mobAttack(fei(v)), 4);
            witness.hurtServer(level, level.damageSources().playerAttack(v.person.player()), 4);
            v.expect(witness.getHealth() == whole, "场上的剑伤到了看热闹的人 " + witness.getHealth() + "/" + whole);
            v.expect(StoryChat.wuxia.river.active(v.id), "剑带到看热闹的人，这一场就停了");
            var husk = EntityTypes.HUSK.create(level, EntitySpawnReason.EVENT);
            husk.snapTo(fei(v).position());
            level.addFreshEntity(husk);
            fei(v).hurtServer(level, level.damageSources().mobAttack(husk), 1);
            husk.discard();
        }).thenWaitUntil(() -> v.expect(!StoryChat.wuxia.river.active(v.id), "被人搅了没收场"))
                .thenExecute(() -> {
                    v.expect(trail(v).contains(Outcome.INTERRUPTED.key), "没算被搅 " + trail(v));
                    v.expect(v.journey().getSeat() == WuxiaRules.FIRST_SEAT && fei(v).getMainHandItem().is(star()),
                            "作废也动了席位或剑");
                    v.expect(StoryChat.wuxia.river.wager(v.person.player(), fei(v))
                            .equals(Optional.of("river.wager.closed")), "作废当天又能赌");
                }), v);
    }

    @GameTest(maxTicks = LIMIT, environment = ENVIRONMENT + "perch")
    public void perchingOutOfReachVoidsTheWager(GameTestHelper test) {
        // 垒两格柱子站上去不下来：过了十来秒他不等了。作废，席位、剑都不动。
        var v = new Visit(test);
        var foot = new net.minecraft.core.BlockPos[1];
        int[] ticks = new int[1];
        close(accepted(v, 8).thenExecute(() -> {
            var level = v.person.player().level();
            foot[0] = inward(v, 3);
            level.setBlockAndUpdate(foot[0], net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(foot[0].above(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            v.scene.move(foot[0].above(2));
        }).thenWaitUntil(() -> {
            ticks[0]++;
            v.expect(!StoryChat.wuxia.river.active(v.id), "躲在柱子上，赌局一直不收 " + trail(v));
        }).thenExecute(() -> {
            var level = v.person.player().level();
            boolean whole = !level.getBlockState(foot[0]).isAir() && !level.getBlockState(foot[0].above()).isAir();
            level.removeBlock(foot[0].above(), false);
            level.removeBlock(foot[0], false);
            System.out.println("[赌剑] 躲在高处，第 " + ticks[0] + " 刻作罢：" + trail(v));
            v.expect(ticks[0] >= dev.kizuna.meridian.humanoid.fabric.HumanoidReach.EVADED_TICKS && whole,
                    "没躲满就收了，或者拆了本人脚下的柱子 " + ticks[0] + "，柱子在 " + whole + "，收场：" + ending(trail(v)));
            v.expect(trail(v).contains("够不着的地方")
                    && WuxiaHallGameTest.spoke(v, fei(v), "river.wager.evaded").isPresent(), "没说为什么不比了 " + trail(v));
            v.expect(v.journey().getSeat() == WuxiaRules.FIRST_SEAT && fei(v).getMainHandItem().is(star()),
                    "作废也动了席位或剑");
        }), v);
    }
}
