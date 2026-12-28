package dev.kizuna.meridian.story.fabric;

import static dev.kizuna.meridian.story.fabric.WuxiaWagerGameTest.gestures;

import dev.kizuna.meridian.forge.divine.DivineArm;
import dev.kizuna.meridian.humanoid.fabric.HumanoidBrain;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReach;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.api.StoryGuardians;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueState;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import dev.kizuna.playeranimation.mobs.MobClipIndex;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

/**
 * 占着地方的两位：山寨大头目单挑输了交出流火、赢了人放你走，不约直接打他他也还手；寒玉洞练功的人听够三声凿冰才起身，
 * 隔久了会忘，赢过他以后凿冰不再惊动他。流火全服一把，用到它的一条自成一批。
 */
public final class GuardianGameTest {
    private static final int LIMIT = 2400;
    private static final BlockPos POST = new BlockPos(3, 2, 3);
    /** 场子边长（格子模板就这么大，最外一圈是墙）、墙高到第几层、本人站在他旁边多远。 */
    private static final int SIDE = 8;
    private static final int WALL = 5;
    private static final double BESIDE = 1.5;
    /** 本人躲上高处以后，这么久他早该退开守着了。 */
    private static final int GAVE_UP = 140;

    private static final String ACCEPT = "gesture_fort_chief_accept";
    private static final String YIELD = "gesture_fort_chief_yield";
    /** 收手势那一刻前后差的几刻。 */
    private static final int SPARE = 3;

    private static final String SIT = "idle_" + DivineGuardians.SITTING;
    private static final String STIR = "gesture_" + DivineGuardians.STIRRED;
    private static final String WAKE = "gesture_" + DivineGuardians.WOKEN;
    /** 比原先选项作废的钟点（600 刻）还久。 */
    private static final int OLD_OFFER = 700;

    private static final class Scene {
        final GameTestHelper test;
        final StoryPlayer person;
        final String site = "test/" + UUID.randomUUID();
        Mob mob;
        boolean armed;

        Scene(GameTestHelper test) {
            this.test = test;
            person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        }

        ServerPlayer player() {
            return person.player();
        }

        /** 铺一块平地，放人，等身体认领好，人站到他跟前。 */
        GameTestSequence place(String id, boolean ember) {
            return PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY).thenExecute(() -> {
                // 铺到场子的边，贴着外圈的屏障：留一格空的话，他冲过头会从边上掉到地板底下。
                for (int x = 0; x < SIDE; x++) {
                    for (int z = 0; z < SIDE; z++) {
                        test.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
                        for (int y = 1; y <= WALL; y++) {
                            if (x == 0 || z == 0 || x == SIDE - 1 || z == SIDE - 1) {
                                test.setBlock(new BlockPos(x, y, z), Blocks.BARRIER);
                            }
                        }
                    }
                }
                // 创造模式的人不受理单挑，也打不伤。
                player().setGameMode(GameType.SURVIVAL);
                mob = StoryGuardians.place(test.getLevel(), id, site, test.absolutePos(POST), 0, ember).orElseThrow();
                test.assertTrue(StoryGuardians.place(test.getLevel(), id, site, test.absolutePos(POST), 0, ember)
                        .equals(Optional.of(mob)), "同一编号放出了第二个人");
                // 隔壁场地也在打：看场子的头目会过去管，这里换成不管旁人的那一种。
                StoryReactions.assign(mob, StoryReactions.RECLUSE, site, test.absolutePos(POST));
            }).thenWaitUntil(() -> test.assertTrue(HumanoidVisitors.ready(mob), "等身体认领"))
                    .thenExecute(this::beside);
        }

        /** 管建筑的仓又来放一次流火那座的头目：在场就认回，不在就再来一个。 */
        void again() {
            mob = StoryGuardians.place(test.getLevel(), "fort_chief", site, test.absolutePos(POST), 0, true /* ember */)
                    .orElseThrow();
        }

        void beside() {
            // 他贴着东墙时站到西边，不站进墙里。
            boolean east = test.relativeVec(mob.position()).x + BESIDE < SIDE - 1.5;
            var at = mob.position().add(east ? BESIDE : -BESIDE, 0, 0);
            player().teleportTo(at.x, at.y, at.z);
        }

        /** 贴着他砍；自己的伤全养好（光补血救不回打残的手，砍到后来没了力气），剑脱了手再拿一把。 */
        void strike() {
            if (player().getHealth() < player().getMaxHealth()) {
                new StoryBodies().mend(player(), "meridian_story_test:mend");
            }
            if (armed && player().getMainHandItem().isEmpty()) {
                armed();
            }
            beside();
            // 测试连接不推玩家的刻，挥击冷却不走：自己推一刻。
            player().doTick();
            player().lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, mob.getEyePosition());
            if (player().getAttackStrengthScale(0) >= 1) {
                player().attack(mob);
            }
        }

        void armed() {
            armed = true;
            player().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.NETHERITE_SWORD));
        }

        void close(GameTestSequence sequence) {
            sequence.thenExecute(() -> mob.discard()).thenExecuteAfter(2, person::close).thenSucceed();
        }
    }

    @GameTest(maxTicks = LIMIT)
    public void duelOfferOutlivesAWalk(GameTestHelper test) {
        // 约单挑的选项没有钟点：走远了点不动，说清是太远；走回来，过了大半分钟，同一行按钮照样能点。
        var s = new Scene(test);
        var before = new int[1];
        var sequence = s.place("fort_chief", false /* ember */).thenExecute(() -> {
            before[0] = s.person.offers().size();
            StoryChat.guardians.talk(s.player(), s.mob);
            test.assertTrue(s.person.offers().size() == before[0] + 1, "没列出单挑的选项");
            var far = s.mob.position().add(12, 0, 0);
            s.player().teleportTo(far.x, far.y, far.z);
            s.person.choose(s.person.offers().getLast());
            test.assertFalse(StoryGuardians.dueling(s.mob), "隔着老远就开打了");
        }).thenExecuteAfter(OLD_OFFER, () -> {
            s.beside();
            s.person.choose(s.person.offers().getLast());
            test.assertTrue(StoryGuardians.dueling(s.mob), "走回来，先前那行按钮点不动了");
        });
        s.close(sequence);
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:guardian_ember")
    public void beatenChiefLivesAndHandsOverTheOnlyEmber(GameTestHelper test) {
        var s = new Scene(test);
        StoryDivine.forget(test.getLevel().getServer(), StoryDivine.FLOWING_EMBER);
        var ember = StoryDivine.carried(StoryDivine.FLOWING_EMBER).getItem();
        var sequence = s.place("fort_chief", true /* ember */).thenExecute(() -> {
            test.assertTrue(s.mob.getMainHandItem().is(ember), "放流火那座的头目手里不是流火");
        }).thenWaitUntil(() -> test.assertTrue(HandBreaks.strike(test, s.mob), "头目的手还没断"))
                .thenExecuteAfter(SPARE, () -> {
            test.assertTrue(HandBreaks.broken(s.mob) && s.mob.getMainHandItem().is(ember)
                    && HandBreaks.dropped(s.mob, ember) == 0, "打断手就掉出一把流火");
            s.armed();
            test.assertTrue(StoryChat.guardians.challenge(s.player(), s.mob) && StoryGuardians.dueling(s.mob),
                    "约单挑没开打");
        }).thenWaitUntil(() -> {
            if (StoryGuardians.winner(test.getLevel(), s.site).isEmpty()) {
                s.strike();
            }
            test.assertTrue(StoryGuardians.winner(test.getLevel(), s.site).isPresent(), "没分出胜负：玩家血 "
                    + s.player().getHealth() + " 手里 " + s.player().getMainHandItem() + " 在 " + s.player().position()
                    + " " + state(s));
        }).thenExecute(() -> {
            test.assertTrue(s.mob.isAlive() && !StoryGuardians.dueling(s.mob), "认输的头目死了，或者还在单挑");
            test.assertTrue(s.mob.getMainHandItem().is(ember) && lying(s).isEmpty(), "还没松手，刀就离了手");
        }).thenExecuteAfter(DivineGuardians.YIELD_RELEASE + 2, () -> {
            var laid = lying(s);
            test.assertTrue(laid.size() == 1 && laid.getFirst().getItem().is(ember), "刀没留在地上 " + laid);
            test.assertTrue(!StoryDivine.bears(s.player(), StoryDivine.FLOWING_EMBER), "没弯腰捡，刀就到了身上");
            test.assertTrue(s.mob.getMainHandItem().isEmpty(), "松了手，后半段手里不是空的 " + s.mob.getMainHandItem());
        }).thenExecuteAfter(MobClipIndex.ticks(YIELD).orElseThrow() - DivineGuardians.YIELD_RELEASE + SPARE, () ->
                test.assertTrue(gestures(s.mob).isEmpty() && s.mob.getMainHandItem().is(TownSabers.STEEL_SABER),
                        "认输做完了没收，或者没换回钢刀 " + gestures(s.mob) + s.mob.getMainHandItem()))
                .thenWaitUntil(() -> {
            // 测试连接不推玩家的刻，碰到地上的东西也不捡：站过去，自己推一刻。
            for (var blade : lying(s)) {
                s.player().teleportTo(blade.getX(), blade.getY(), blade.getZ());
                s.player().doTick();
            }
            test.assertTrue(StoryDivine.bears(s.player(), StoryDivine.FLOWING_EMBER), "走上去捡不起那把刀");
        }).thenExecute(() -> {
            var blades = s.player().getInventory().getNonEquipmentItems().stream().filter(stack -> stack.is(ember))
                    .toList();
            test.assertTrue(blades.size() == 1 && blades.getFirst().has(DivineArm.TYPE)
                    && blades.getFirst().has(DataComponents.WEAPON), "没拿到带编号、能当兵器使的流火 " + blades);
            // 别的寨子就算也说自己放流火，也只有寻常钢刀。
            var other = StoryGuardians.fortChief(test.getLevel(), s.site + "/other",
                    test.absolutePos(new BlockPos(5, 2, 5)), 0, true /* ember */).orElseThrow();
            test.assertTrue(other.getMainHandItem().is(TownSabers.STEEL_SABER), "流火有了第二把");
            other.discard();
            StoryDivine.forget(test.getLevel().getServer(), StoryDivine.FLOWING_EMBER);
        });
        s.close(sequence);
    }

    @GameTest(maxTicks = LIMIT, environment = "meridian_story_test:guardian_ember_once")
    public void neverASecondEmberInTheWorld(GameTestHelper test) {
        // 能多出一把的路子依次走一遍，每刻数一回：断手、重复放人、存盘重载、打死再放、断着手打完、递到一半重载、
        // 刀归了人再打死再放。
        var s = new Scene(test);
        var level = test.getLevel();
        StoryDivine.forget(level.getServer(), StoryDivine.FLOWING_EMBER);
        var ember = StoryDivine.carried(StoryDivine.FLOWING_EMBER).getItem();
        HandBreaks.onlyOne(test, level, ember);
        var sequence = s.place("fort_chief", true /* ember */)
                .thenWaitUntil(() -> test.assertTrue(HandBreaks.strike(test, s.mob), "头目的手还没断"))
                .thenExecuteAfter(SPARE, () -> {
                    s.again();
                    s.mob = HandBreaks.reload(level, s.mob);
                    s.again();
                }).thenExecuteAfter(SPARE, () -> s.mob.kill(level))
                .thenWaitUntil(() -> test.assertTrue(s.mob.isRemoved(), "头目还没倒下"))
                .thenExecute(s::again)
                .thenWaitUntil(() -> test.assertTrue(HumanoidVisitors.ready(s.mob), "等身体认领"))
                .thenExecute(() -> {
                    test.assertTrue(s.mob.getMainHandItem().is(ember), "没人赢过，再放来的手里不是流火");
                    s.beside();
                    s.armed();
                    test.assertTrue(StoryChat.guardians.challenge(s.player(), s.mob), "约单挑没开打");
                }).thenWaitUntil(() -> {
                    if (StoryGuardians.winner(level, s.site).isEmpty()) {
                        HandBreaks.strike(test, s.mob);
                        s.strike();
                    }
                    test.assertTrue(StoryGuardians.winner(level, s.site).isPresent(), "没分出胜负：血 "
                            + s.mob.getHealth());
                }).thenExecuteAfter(SPARE, () -> {
                    test.assertTrue(StoryHandover.busy(s.mob), "没在递刀，测不到递到一半");
                    s.mob = HandBreaks.reload(level, s.mob);
                    test.assertTrue(s.mob.getMainHandItem().is(TownSabers.STEEL_SABER), "刀已经归了人，载入的他还拿着流火");
                    s.again();
                }).thenWaitUntil(() -> {
                    for (var blade : lying(s)) {
                        s.player().teleportTo(blade.getX(), blade.getY(), blade.getZ());
                        s.player().doTick();
                    }
                    test.assertTrue(StoryDivine.bears(s.player(), StoryDivine.FLOWING_EMBER), "递到一半重载，刀没了");
                }).thenExecute(() -> s.mob.kill(level))
                .thenWaitUntil(() -> test.assertTrue(s.mob.isRemoved(), "头目还没倒下"))
                .thenExecute(s::again)
                .thenExecuteAfter(SPARE, () -> {
                    test.assertTrue(s.mob.getMainHandItem().is(TownSabers.STEEL_SABER)
                            && HandBreaks.census(level, ember) == 1, "刀归了人，数目不是一把 " + HandBreaks.census(level, ember));
                    StoryDivine.forget(level.getServer(), StoryDivine.FLOWING_EMBER);
                });
        s.close(sequence);
    }

    /** 他身边地上的东西。 */
    private static List<ItemEntity> lying(Scene s) {
        return s.test.getLevel().getEntitiesOfClass(ItemEntity.class, s.mob.getBoundingBox().inflate(2));
    }

    @GameTest(maxTicks = 2 * LIMIT)
    public void losingTheDuelLeavesYouStanding(GameTestHelper test) {
        var s = new Scene(test);
        // 诊断：开打以后他挨着了几下、够得着几刻、看得见几刻。
        int[] seen = new int[6];
        var forms = new java.util.TreeMap<String, Integer>();
        float[] last = {s.player().getHealth()};
        s.close(s.place("fort_chief", false /* ember */).thenExecute(() -> test.assertTrue(
                StoryChat.guardians.challenge(s.player(), s.mob)
                        && gestures(s.mob).equals(List.of(ACCEPT)), "约单挑没开打，或者没应战 " + gestures(s.mob)))
                .thenExecuteAfter(DivineGuardians.ACCEPT + SPARE, () -> test.assertTrue(
                        !gestures(s.mob).contains(ACCEPT), "应战做完了还停在末帧"))
                .thenWaitUntil(() -> {
                    seen[0]++;
                    seen[1] += last[0] - s.player().getHealth() >= TELLING ? 1 : 0;
                    last[0] = s.player().getHealth();
                    seen[2] += s.mob.isWithinMeleeAttackRange(s.player()) ? 1 : 0;
                    seen[3] += s.mob.hasLineOfSight(s.player()) ? 1 : 0;
                    seen[4] += HumanoidBrain.blocksMelee(s.mob) ? 1 : 0;
                    seen[5] += casting(s.mob) ? 1 : 0;
                    forms.merge(form(s.mob), 1, Integer::sum);
                    test.assertTrue(!StoryGuardians.dueling(s.mob), "站着挨打没分出胜负：血 " + s.player().getHealth()
                            + "/" + s.player().getMaxHealth() + " 刻、挨打、够得着、看得见、腾不出手、正出功法 "
                            + java.util.Arrays.toString(seen) + " 玩家在 " + s.player().position() + " " + state(s));
                })
                .thenExecute(() -> {
                    System.out.println("[守兵器] 站着不还手，输在第 " + seen[0] + " 刻，挨了 " + seen[1] + " 下，腾不出手、正出功法 "
                            + seen[4] + "、" + seen[5] + " 刻，各式刻数 " + forms + "，本人血 "
                            + s.player().getHealth());
                    // 血掉到线上，或者挨了要命的一下被拦住：后一种全身的血可以还高着。
                    test.assertTrue(s.player().isAlive() && s.player().getHealth() < s.player().getMaxHealth(),
                            "人死了，或者没挨打就收了 " + s.player().getHealth());
                    test.assertTrue(StoryGuardians.winner(test.getLevel(), s.site).isEmpty(), "输了也算赢过他");
                }));
    }

    @GameTest(maxTicks = LIMIT)
    public void perchingOutOfReachVoidsTheDuel(GameTestHelper test) {
        // 开打以后站到两格高的柱子上不下来：他不对空出招，退开守着，柱子不拆，过了十来秒这一场不算；下来还能再约。
        var s = new Scene(test);
        var perch = new BlockPos(5, 2, 5);
        int[] seen = new int[2];
        s.close(s.place("fort_chief", false /* ember */).thenExecute(() -> {
            test.setBlock(perch, Blocks.STONE);
            test.setBlock(perch.above(), Blocks.STONE);
            test.assertTrue(StoryChat.guardians.challenge(s.player(), s.mob), "约单挑没开打");
            var top = net.minecraft.world.phys.Vec3.atBottomCenterOf(test.absolutePos(perch.above(2)));
            s.player().teleportTo(top.x, top.y, top.z);
        }).thenWaitUntil(() -> {
            seen[0]++;
            // 头几秒他在找路、运气备战；退开以后就不该再有出招。
            seen[1] += seen[0] > GAVE_UP && casting(s.mob) ? 1 : 0;
            test.assertTrue(!StoryGuardians.dueling(s.mob), "躲在柱子上，这一场一直不收 " + seen[0] + " " + state(s));
        }).thenExecute(() -> {
            System.out.println("[守兵器] 躲在高处，第 " + seen[0] + " 刻作罢，其间出招 " + seen[1] + " 刻，本人血 "
                    + s.player().getHealth());
            test.assertTrue(seen[0] >= HumanoidReach.EVADED_TICKS, "没躲满就收了 " + seen[0]);
            test.assertTrue(seen[1] == 0, "够不着还对空出招 " + seen[1] + " 刻");
            test.assertTrue(StoryGuardians.winner(test.getLevel(), s.site).isEmpty() && s.player().isAlive(), "躲着也算赢了");
            test.assertTrue(test.getBlockState(perch).is(Blocks.STONE) && test.getBlockState(perch.above()).is(Blocks.STONE),
                    "把本人脚下的柱子拆了");
            s.beside();
            test.assertTrue(StoryChat.guardians.challenge(s.player(), s.mob), "下来以后不能再约");
        }));
    }

    @GameTest(maxTicks = LIMIT)
    public void aBrokenHandoverFinishesOnTheSpot(GameTestHelper test) {
        // 交到一半看的人走远、他挨了别人一下：都当场交完、收手势、配回兵器，不停在半截上。
        var s = new Scene(test);
        int[] calls = new int[2];
        Runnable begin = () -> {
            StoryHandover.begin(s.mob, s.player(), "fort_chief_yield", DivineGuardians.YIELD_RELEASE,
                    taker -> calls[0]++, () -> {
                        calls[1]++;
                        s.mob.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(TownSabers.STEEL_SABER));
                    });
            test.assertTrue(gestures(s.mob).equals(List.of(YIELD)) && StoryHandover.busy(s.mob), "手势没起播");
        };
        s.close(s.place("fort_chief", false /* ember */).thenExecute(begin).thenExecuteAfter(SPARE, () -> {
            test.assertTrue(calls[0] == 0 && calls[1] == 0, "没人打断，提前松了手");
            // 往上走远：横着出格子会被邻格清场。
            s.player().teleportTo(s.mob.getX(), s.mob.getY() + 20, s.mob.getZ());
        }).thenExecuteAfter(SPARE, () -> {
            test.assertTrue(gestures(s.mob).isEmpty() && !StoryHandover.busy(s.mob) && calls[0] == 1 && calls[1] == 1,
                    "人走远了没当场收 " + gestures(s.mob) + calls[0] + calls[1]);
            s.beside();
            begin.run();
        }).thenExecuteAfter(SPARE, () -> {
            var level = test.getLevel();
            var husk = EntityTypes.HUSK.create(level, EntitySpawnReason.EVENT);
            husk.snapTo(s.mob.position());
            level.addFreshEntity(husk);
            test.assertTrue(s.mob.hurtServer(level, level.damageSources().mobAttack(husk), 1), "那一下没打上");
            husk.discard();
        }).thenExecuteAfter(SPARE, () -> test.assertTrue(!gestures(s.mob).contains(YIELD) && calls[0] == 2
                && calls[1] == 2 && s.mob.getMainHandItem().is(TownSabers.STEEL_SABER),
                "挨了打没当场收 " + gestures(s.mob) + calls[0] + calls[1])));
    }

    @GameTest(maxTicks = LIMIT)
    public void chiefStruckWithoutADuelFightsBack(GameTestHelper test) {
        var s = new Scene(test);
        s.close(s.place("fort_chief", false /* ember */).thenWaitUntil(() -> {
            if (!HumanoidReactions.busy(s.mob)) {
                s.strike();
            }
            test.assertTrue(HumanoidReactions.busy(s.mob), "挨了打没反应");
        })
                .thenWaitUntil(() -> test.assertTrue(s.player().getHealth() < s.player().getMaxHealth(), "他没还手")));
    }

    @GameTest(maxTicks = LIMIT)
    public void hermitWakesOnTheThirdChip(GameTestHelper test) {
        var s = new Scene(test);
        var level = test.getLevel();
        s.close(s.place("ice_sitter", false /* ember */).thenWaitUntil(() -> test.assertTrue(playing(s.mob, SIT),
                "没在打坐")).thenExecute(() -> {
            test.assertTrue(StoryGuardians.iceBroken(level, s.site, s.player()) == 1
                    && !HumanoidReactions.busy(s.mob), "头一声没记上，或就动了手");
            test.assertTrue(playing(s.mob, STIR), "头一声肩膀没动");
        }).thenExecuteAfter(MobClipIndex.ticks(STIR).orElseThrow() + SPARE, () -> {
            test.assertTrue(!playing(s.mob, STIR) && playing(s.mob, SIT), "肩膀动完没接着坐 " + state(s));
            test.assertTrue(StoryGuardians.iceBroken(level, s.site, s.player()) == 2
                    && !HumanoidReactions.busy(s.mob), "第二声就起身了");
            test.assertTrue(StoryGuardians.iceBroken(level, s.site, s.player()) == 3, "第三声没记上");
            test.assertTrue(playing(s.mob, WAKE), "第三声没起身");
            test.assertTrue(StoryGuardians.iceBroken(level, s.site, s.player()) == 0, "正在起身还数动静");
        }).thenExecuteAfter(MobClipIndex.ticks(WAKE).orElseThrow() - SPARE, () -> test.assertTrue(playing(s.mob, WAKE)
                && !playing(s.mob, SIT) && !playing(s.mob, "calm_guard_up") && !HumanoidReactions.busy(s.mob),
                "没起完身就起架、动手，或者底下还坐着"))
                .thenExecuteAfter(2 * SPARE, () -> test.assertTrue(!playing(s.mob, WAKE), "起身做完没收"))
                .thenWaitUntil(() -> test.assertTrue(HumanoidReactions.busy(s.mob), "起了身没动手"))
                .thenExecuteAfter(1, () -> test.assertTrue(MobAnimationServer.snapshot(s.mob).stream()
                        .noneMatch(request -> request.getPlay().getAnimationId().equals("calm_guard_up")),
                        "起架做完了还停在末帧")).thenExecute(s::armed)
                .thenWaitUntil(() -> {
            if (StoryGuardians.winner(level, s.site).isEmpty()) {
                s.strike();
            }
            test.assertTrue(StoryGuardians.winner(level, s.site).equals(Optional.of(s.player().getUUID())),
                    "没打赢他：血 " + s.mob.getHealth());
        }).thenExecute(() -> test.assertTrue(s.mob.isAlive()
                && StoryGuardians.iceBroken(level, s.site, s.player()) == 0, "赢过他以后凿冰还惊动他")));
    }

    @GameTest(maxTicks = LIMIT)
    public void hermitStruckWhileSittingStopsSitting(GameTestHelper test) {
        var s = new Scene(test);
        s.close(s.place("ice_sitter", false /* ember */).thenWaitUntil(() -> test.assertTrue(playing(s.mob, SIT),
                "没在打坐")).thenWaitUntil(() -> {
            if (!HumanoidReactions.busy(s.mob)) {
                s.strike();
            }
            test.assertTrue(HumanoidReactions.busy(s.mob), "坐着挨了打没反应");
        }).thenExecuteAfter(SPARE, () -> test.assertFalse(playing(s.mob, SIT), "挨了打还坐着打")));
    }

    @GameTest(maxTicks = 2 * LIMIT)
    public void hermitGoesBackToSittingWhenYouPerch(GameTestHelper test) {
        // 打他一下就爬到两格高的柱子上：他够不着，过了十来秒不理了，走回原处接着打坐。
        var s = new Scene(test);
        var perch = new BlockPos(5, 2, 5);
        s.close(s.place("ice_sitter", false /* ember */).thenWaitUntil(() -> test.assertTrue(playing(s.mob, SIT),
                "没在打坐")).thenWaitUntil(() -> {
            if (!HumanoidReactions.busy(s.mob)) {
                s.strike();
            }
            test.assertTrue(HumanoidReactions.busy(s.mob), "坐着挨了打没反应");
        }).thenExecuteAfter(SPARE, () -> {
            test.assertFalse(playing(s.mob, SIT), "挨了打还坐着打");
            test.setBlock(perch, Blocks.STONE);
            test.setBlock(perch.above(), Blocks.STONE);
            var top = net.minecraft.world.phys.Vec3.atBottomCenterOf(test.absolutePos(perch.above(2)));
            s.player().teleportTo(top.x, top.y, top.z);
        }).thenWaitUntil(() -> test.assertTrue(playing(s.mob, SIT), "没回去坐下 " + state(s))).thenExecute(() -> {
            test.assertTrue(s.mob.blockPosition().equals(test.absolutePos(POST)), "没坐回原处 " + state(s));
            test.assertTrue(StoryGuardians.winner(test.getLevel(), s.site).isEmpty(), "躲着也算赢了");
        }));
    }

    /** 他至少要打中这么多下。 */
    private static final int HIS_HITS = 4;
    /** 掉血不到这么多的不算打中：流血、受击间隔里蹭到的一下都会让血少一点点。 */
    private static final float TELLING = 0.1F;

    /** 无甲、拿钻石剑、伤不补，贴着他冷却一满就砍，数挨了几下；他打够了数或者分出了胜负就停。 */
    private static GameTestSequence press(GameTestSequence sequence, Scene s, String who) {
        var level = s.test.getLevel();
        float[] last = new float[1];
        // 打中几下、本人砍几下；诊断：他腾不出手的刻数、本人还在受击间隔里的刻数、一共几刻、他正出功法的刻数、他够不着的刻数、他被制住的刻数。
        int[] hits = new int[8];
        var forms = new java.util.TreeMap<String, Integer>();
        return sequence.thenExecute(() -> {
            new StoryBodies().mend(s.player(), "meridian_story_test:mend");
            s.player().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_SWORD));
            last[0] = s.player().getHealth();
        }).thenWaitUntil(() -> {
            if (s.player().getHealth() < last[0]) {
                hits[0] += last[0] - s.player().getHealth() >= TELLING ? 1 : 0;
                System.out.println("[守兵器] " + who + "算数的第 " + hits[0] + " 下，本人血 " + last[0] + "→" + s.player().getHealth()
                        + "，他血 " + s.mob.getHealth() + "，本人已砍 " + hits[1]);
            }
            last[0] = s.player().getHealth();
            hits[2] += HumanoidBrain.blocksMelee(s.mob) ? 1 : 0;
            hits[3] += s.player().invulnerableTime > 10 ? 1 : 0;
            hits[4]++;
            hits[5] += casting(s.mob) ? 1 : 0;
            hits[6] += s.mob.isWithinMeleeAttackRange(s.player()) ? 0 : 1;
            hits[7] += dev.kizuna.meridian.humanoid.fabric.HumanoidRestrictions.locked(s.mob) ? 1 : 0;
            forms.merge(form(s.mob), 1, Integer::sum);
            boolean over = StoryGuardians.winner(level, s.site).isPresent();
            if (!over && hits[0] < HIS_HITS) {
                if (s.player().distanceTo(s.mob) > 2.6) {
                    s.beside();
                }
                s.player().doTick();
                s.player().lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                        s.mob.getEyePosition());
                if (s.player().getAttackStrengthScale(0) >= 1) {
                    s.player().attack(s.mob);
                    hits[1]++;
                }
            }
            s.test.assertTrue(over || hits[0] >= HIS_HITS, who + "只打中 " + hits[0] + " 下，本人砍了 " + hits[1]
                    + " 下，本人血 " + s.player().getHealth() + " " + state(s));
        }).thenExecute(() -> {
            System.out.println("[守兵器] " + who + "打中 " + hits[0] + " 下，本人砍了 " + hits[1] + " 下，他剩 "
                    + s.mob.getHealth() + "/" + s.mob.getMaxHealth() + "，腾不出手、受击间隔、一共几刻、正出功法、够不着、被制住 " + hits[2] + "、"
                    + hits[3] + "、" + hits[4] + "、" + hits[5] + "、" + hits[6] + "、" + hits[7]
                    + "，各式刻数 " + forms);
            s.test.assertTrue(hits[0] >= HIS_HITS, "站着硬砍，" + who + "只打中 " + hits[0] + " 下就输了");
        });
    }

    @GameTest(maxTicks = LIMIT)
    public void chiefLandsBlowsOnAStandingSwordsman(GameTestHelper test) {
        var s = new Scene(test);
        s.close(press(s.place("fort_chief", false /* ember */).thenExecute(() -> test.assertTrue(
                StoryChat.guardians.challenge(s.player(), s.mob), "约单挑没开打")), s, "大头目"));
    }

    @GameTest(maxTicks = LIMIT)
    public void hermitLandsBlowsOnAStandingSwordsman(GameTestHelper test) {
        var s = new Scene(test);
        s.close(press(s.place("ice_sitter", false /* ember */), s, "练功的人"));
    }

    /** 他此刻正出着一式。 */
    private static boolean casting(Mob mob) {
        return !form(mob).isEmpty();
    }

    /** 他此刻正出着的一式；没有为空串。 */
    private static String form(Mob mob) {
        return TechniqueFabric.service().observe(mob.getUUID()).map(seen -> TechniqueState.read(seen.body()))
                .filter(progress -> progress.hasActiveCast())
                .map(progress -> progress.getActiveCast().getRequest().getTechnique().getId()).orElse("");
    }

    /** 出错时说清他当时的样子。 */
    private static String state(Scene s) {
        var clips = MobAnimationServer.snapshot(s.mob).stream().map(request -> request.getPlay().getAnimationId()).toList();
        return "剪辑 " + clips + " 标签 " + s.mob.entityTags() + " 无 AI " + s.mob.isNoAi() + " 目标 " + s.mob.getTarget()
                + " 在 " + s.mob.position() + " 速度 " + s.mob.getDeltaMovement() + " 着地 " + s.mob.onGround() + " 血 "
                + s.mob.getHealth() + " 上回打他的 " + s.mob.getLastDamageSource() + " 手里 " + s.mob.getMainHandItem();
    }

    private static boolean playing(Mob mob, String clip) {
        return MobAnimationServer.snapshot(mob).stream()
                .anyMatch(request -> request.getPlay().getAnimationId().equals(clip));
    }

    @GameTest(maxTicks = LIMIT + DivineGuardians.QUIET)
    public void patienceLetsTheNoiseFade(GameTestHelper test) {
        var s = new Scene(test);
        var level = test.getLevel();
        s.close(s.place("ice_sitter", false /* ember */).thenExecute(() -> {
            StoryGuardians.iceBroken(level, s.site, s.player());
            StoryGuardians.iceBroken(level, s.site, s.player());
        }).thenExecuteAfter(DivineGuardians.QUIET, () -> test.assertTrue(
                StoryGuardians.iceBroken(level, s.site, s.player()) == 2 && !HumanoidReactions.busy(s.mob),
                "静了一分钟，动静没消掉一份")));
    }
}
