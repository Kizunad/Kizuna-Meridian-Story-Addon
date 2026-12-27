package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaMatch;
import dev.kizuna.meridian.story.server.JianghuRumors;
import dev.kizuna.meridian.story.server.OriginGoals;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.taunts.fabric.BubblePayload;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

/**
 * 村外一擂、一名证人：三种取向的首站、证钱只入账一次、重登与同村两人各记各的；
 * 擂约只认格住来拳之后的亲手还击，打实算输、下擂与搅场作罢，输了要到下一个在线日才能再约。
 */
public final class WuxiaGameTest {
    private static final int LIMIT = 900;
    private static final BlockPos REGION = new BlockPos(21_000, 0, 21_000);
    private static final int LANE = 96;
    private static final int RELOG = 8;
    private static final int SETTLE = 2;
    /** 抢攻那一下的受击无敌要过去，第二下才打得进。 */
    private static final int HURT_COOLDOWN = 12;
    /** 收架后的收势与受击僵直都过去，挥击才放行；仍在他第二拳之前。 */
    private static final int LOWERED = 8;
    private static final int APTITUDE_50 = 2;
    private static final int LATER = 1;
    private static final int RESTING_LANE = 77;
    private static final int CHOICE_LANE = 90;
    /** 从前按钮只有 600 刻，等过了它再点。 */
    private static final int PAST_OLD_DEADLINE = 700;
    /** 往全服共用的账本里报败、再治好：单独一批跑，不和看账本心境的用例同时。 */
    private static final String VILLAGE_RESTING = "meridian_story_test:village_resting";
    private static final String P = WuxiaRoad.PREFIX;

    static final class Visit {
        final GameTestHelper test;
        final UUID id;
        StoryPlayer person;
        WuxiaScene scene;

        Visit(GameTestHelper test) {
            this.test = test;
            id = StoryPlayer.offered(test, PhysiqueScene.ORDINARY);
            person = StoryPlayer.join(test, id);
            // 账本全服一份：别的用例刚把席主打败，不该让这条用例吃养伤的回绝。专测回绝的用例自己 regardRest。
            StoryNotables.overlookRest(id);
        }

        /** 同一口钟前的另一名玩家，出身已经选好。 */
        Visit(GameTestHelper test, StoryPlayer person, WuxiaScene scene) {
            this.test = test;
            this.person = person;
            this.scene = scene;
            id = person.player().getUUID();
            StoryNotables.overlookRest(id);
        }

        /** 到钟前、钟边三人已叫齐站好：要从「人已到齐」开始的用例走这里。 */
        GameTestSequence arrive(int lane) {
            return bare(lane)
                    .thenWaitUntil(() -> expect(scene.gatherOutOfSight() == WuxiaVillage.Gathering.READY,
                            "等待钟边三人站到岗位：" + scene.roll()));
        }

        /** 到钟前，钟边还没人：敲钟叫人的专测从这里起。 */
        GameTestSequence bare(int lane) {
            return PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                    .thenExecute(() -> {
                        scene = new WuxiaScene(person.player(), REGION.east(lane * LANE));
                        // 钟边三人从暗处走来、约下以后走开，都要钟四周的地面在跑实体；车道固定，撑起来就不放。
                        WalkInGround.keep(person.player().level(), scene.village.bell());
                    })
                    .thenWaitUntil(() -> expect(scene.ready(), "等待村钟登记和剧情进度"))
                    .thenWaitUntil(BackgroundWait.until(test, () -> expect(scene.loaded(),
                            "等待钟边的实体分区载入：" + scene.posts())));
        }

        WuxiaJourney journey() {
            return StoryChat.wuxia.records.read(person.player()).orElseThrow();
        }

        void expect(boolean ok, String why) {
            test.assertTrue(ok, why);
        }

        StoryPlayer.Invitation latest() {
            var offers = person.offers(WuxiaRoad.ACTION);
            expect(!offers.isEmpty(), "聊天里没有江湖路的选项");
            return offers.getLast();
        }

        /** 重登回到同一口钟：换上新的玩家对象，等钟边三人重新载入。 */
        GameTestSequence rejoin(GameTestSequence sequence) {
            return sequence.thenExecuteAfter(RELOG, () -> person = StoryPlayer.join(test, id))
                    .thenWaitUntil(() -> expect(StoryChat.wuxia.records.read(person.player()).isPresent(), "等待重登"))
                    .thenExecute(() -> {
                        scene = scene.with(person.player());
                        // 存档里的朝向可能正对着岗位：有人盯着，离岗的人照规矩不现身。背朝钟等他们回来。
                        scene.turnAway();
                    })
                    .thenWaitUntil(BackgroundWait.until(test, () -> expect(scene.assembled(),
                            "等待钟边三人重新载入：" + scene.roll() + "；" + scene.watch())));
        }

        /** 潜行点钟，选取向，再选资质 50。 */
        void start(Path path) {
            scene.ringBell();
            expect(scene.assembled(), "钟边三人没有站齐：" + scene.roll() + "，钟边说没地方 " + replied(person, "no_room"));
            var paths = latest();
            expect(labels(paths).equals(List.of(P + "path.sword", P + "path.kin", P + "path.debt", P + "later")),
                    "村钟没列出三种取向 " + labels(paths));
            person.choose(paths, path.ordinal());
            var aptitudes = latest();
            expect(labels(aptitudes).size() == WuxiaRules.APTITUDES.size() + LATER, "资质没有五档可选");
            person.choose(aptitudes, APTITUDE_50);
            var journey = journey();
            expect(journey.getPath().equals(path.key) && journey.getAptitude() == WuxiaRules.APTITUDES.get(APTITUDE_50),
                    "开局没有存下取向与资质 " + journey);
            expect(journey.getMorality() == path.morality, "起始品德 " + journey.getMorality());
            expect(said(person, scene.actor(path.first), Component.translatable(P + "invite." + path.key)),
                    "首站当事人没有先开口邀请");
        }

        /** 先找错的人只得指路，再找本取向的首站当事人。 */
        void meet(Path path) {
            start(path);
            var other = Contact.FIGHTER;
            if (path == Path.SWORD) {
                other = Contact.CLERK;
            }
            scene.talk(other);
            expect(!journey().getIntroduced(), "别的当事人抢先接待了");
            expect(said(person, scene.actor(other), Component.translatable(P + "redirect." + path.key)),
                    "找错人时没有指路");
            scene.talk(path.first);
            expect(journey().getIntroduced(), "首站当事人没有接待");
            expect(said(person, scene.actor(path.first), Component.translatable(P + "meet." + path.key)),
                    "首站当事人没有说出他知道的事");
        }

        void challenge() {
            scene.talk(Contact.FIGHTER);
            var terms = latest();
            expect(labels(terms).getFirst().equals(P + "challenge"), "贺灯草没有给上擂选项 " + labels(terms));
            person.choose(terms, 0);
            expect(StoryChat.wuxia.bouts.active(id), "擂约没有开场");
        }

        Optional<WuxiaMatch> lastMatch() {
            return WuxiaRules.lastMatch(journey(), Contact.FIGHTER);
        }
    }

    /** 管理员指令让这位人物今天起不再养伤。账本全服一份：专测养伤的用例开头清一次、收场前再清一次。 */
    static void mend(Visit v, String notable) {
        var server = v.test.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "meridian debug notables heal " + notable);
        v.expect(Notables.restingLeft(server, notable).equals(Optional.of(0)), "治过以后还在养伤 " + notable);
    }

    /** 往账本报一场败让这位人物进养伤，并让这名应约人照账本吃回绝；返回他从今天算起还要养几日。 */
    static int layUp(Visit v, String notable) {
        var server = v.test.getLevel().getServer();
        mend(v, notable);
        StoryNotables.regardRest(v.id);
        v.expect(Notables.defeated(server, notable, UUID.randomUUID()), "败场没记上");
        int left = Notables.restingLeft(server, notable).orElse(0);
        v.expect(left > 0, "败了以后没进养伤");
        return left;
    }

    /** 身上带着的东西，一格一条：比前后有没有被动过。 */
    /** 养伤回绝那一下的手势点上了没有：摆手，不是拳架。标签由 PA-Mobs 下一刻读走，所以要在回绝的同一刻查。 */
    static boolean wavedOff(net.minecraft.world.entity.Entity actor) {
        return actor.entityTags().contains(StoryScrolls.GESTURE + StoryNotables.WAVE_OFF);
    }

    static List<String> carried(Visit v) {
        return v.person.player().getInventory().getNonEquipmentItems().stream().map(ItemStack::toString).toList();
    }

    static List<String> labels(StoryPlayer.Invitation invitation) {
        return invitation.buttons().stream()
                .map(button -> button.getSiblings().getFirst().getContents())
                .map(contents -> ((TranslatableContents) contents).getKey())
                .toList();
    }

    static boolean said(StoryPlayer person, Mob actor, Component line) {
        return person.packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                .anyMatch(bubble -> bubble.entityId() == actor.getId() && bubble.line().equals(line));
    }

    static boolean replied(StoryPlayer person, String key) {
        return person.chat().stream().anyMatch(message -> message.getContents() instanceof TranslatableContents text
                && text.getKey().equals(P + key));
    }

    private static void route(GameTestHelper test, Path path) {
        var v = new Visit(test);
        v.arrive(path.ordinal()).thenExecute(() -> {
            v.meet(path);
            var offered = labels(v.latest());
            var fare = List.of(P + Fare.REFUND.act, P + Fare.KEEP.act, P + "later");
            if (path.first == Contact.FIGHTER) {
                v.expect(offered.equals(List.of(P + "challenge", P + Fare.REFUND.act, P + Fare.KEEP.act, P + "later")),
                        "贺灯草的选项 " + offered);
            } else if (path.first == Contact.WITNESS) {
                var asking = List.of(P + Fare.REFUND.act, P + Fare.KEEP.act, P + "ask_ferry", P + "later");
                v.expect(offered.equals(asking), "船娘的选项 " + offered);
            } else {
                v.expect(offered.equals(fare), "首站当事人的选项 " + offered);
            }
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void choosingAPathLeavesTheOrdinaryQuestHidden(GameTestHelper test) {
        // 平常出身的长线（候选四「老汤淡了」，暂定）还没接上：在村钟定下取向，目标包仍只有来历钩子，不弹横幅。
        var v = new Visit(test);
        v.arrive(11).thenWaitUntil(() -> GoalChecks.baseline(test, v.person, OriginGoals.ORDINARY))
                .thenExecute(() -> v.start(Path.KIN))
                .thenWaitUntil(() -> test.assertTrue(!v.journey().getPath().isEmpty(), "没定下取向"))
                .thenExecute(() -> GoalChecks.hidden(test, v.person, OriginGoals.ORDINARY))
                .thenExecute(v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void learningTheSleeveFistPutsAwayTheOrdinaryOpening(GameTestHelper test) {
        // 平常出身开局没有功法：「江湖」窗的目标一节里「起步」指向村里拳师，学全袖手拳上卷就收起，不弹横幅，也不透露长线。
        var v = new Visit(test);
        v.arrive(13).thenWaitUntil(() -> GoalChecks.baseline(test, v.person, OriginGoals.ORDINARY))
                .thenExecute(() -> GoalChecks.opening(test, v.person, List.of(OriginGoals.FIST)))
                .thenExecute(() -> {
                    var service = TechniqueFabric.service();
                    var volume = service.registry().findVolume(OriginOpenings.OUTER_FIST).orElseThrow();
                    volume.getTechniquesList().forEach(technique -> service.learn(v.id, technique));
                })
                .thenWaitUntil(() -> GoalChecks.opening(test, v.person, List.of()))
                .thenExecute(() -> GoalChecks.hidden(test, v.person, OriginGoals.ORDINARY))
                .thenExecute(v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void swordMeetsFighterFirst(GameTestHelper test) {
        route(test, Path.SWORD);
    }

    @GameTest(maxTicks = LIMIT)
    public void kinMeetsBoatwomanFirst(GameTestHelper test) {
        route(test, Path.KIN);
    }

    @GameTest(maxTicks = LIMIT)
    public void debtMeetsClerkFirst(GameTestHelper test) {
        route(test, Path.DEBT);
    }

    @GameTest(maxTicks = LIMIT)
    public void fareBooksOnceAcrossClicksAndRelog(GameTestHelper test) {
        // 同一张邀请点两下、重登后再点旧邀请、绕过聊天直接再记一笔，都只认第一次退款。
        var v = new Visit(test);
        var saved = new StoryPlayer.Invitation[1];
        var sequence = v.arrive(3).thenExecute(() -> {
            v.meet(Path.SWORD);
            saved[0] = v.latest();
            v.person.choose(saved[0], 1);
            v.person.choose(saved[0], 1);
            v.expect(v.journey().getMorality() == WuxiaRules.FARE, "同一张邀请入了两次账 " + v.journey());
            v.expect(replied(v.person, "paid.refund"), "退款没有回话");
            // 当着贺灯草的面退的：他记这名玩家一分好，点两下也只记一次。
            int favor = Notables.relation(test.getLevel().getServer(), StoryNotables.key(Contact.FIGHTER.key), v.id)
                    .orElseThrow().getFavor();
            v.expect(favor == StoryNotables.REFUND_FAVOR, "当面退证钱以后贺灯草对这名玩家的好感是 " + favor);
            v.person.close();
        });
        v.rejoin(sequence).thenExecute(() -> {
            v.person.choose(saved[0], 2);
            var records = StoryChat.wuxia.records;
            var keep = records.change(v.person.player(), (journey, day) ->
                    WuxiaRules.settle(journey, Fare.KEEP));
            v.expect(!keep, "同案重登后又记了一笔扣证钱");
            var journey = v.journey();
            v.expect(journey.getMorality() == WuxiaRules.FARE && journey.getRecentCount() == 2
                    && journey.getLedgerMap().keySet().equals(java.util.Set.of("opening/sword", "ferry_fare/refund")),
                    "重登后的品德账 " + journey);
            v.scene.talk(Contact.WITNESS);
            var witness = v.scene.actor(Contact.WITNESS);
            var band = Component.translatable(P + "band." + Band.NEUTRAL.key);
            var clue = Component.translatable(P + "clue." + Contact.WITNESS.key, v.person.player().getName(),
                    "+8", band);
            v.expect(said(v.person, witness, clue), "再问船娘时没读出姓名、品德和假押线索");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT + PAST_OLD_DEADLINE)
    public void originPathQuestionOutlivesTheOldDeadlineAndDeath(GameTestHelper test) {
        // 选完出身列的「去向」：过了从前的三十秒、中间倒下过一回，照样能点。
        var v = new Visit(test);
        test.onEachTick(() -> v.person.tickConnection());
        var saved = new StoryPlayer.Invitation[1];
        v.bare(CHOICE_LANE).thenWaitUntil(() -> v.expect(!v.person.offers(WuxiaRoad.ACTION).isEmpty(), "没问去向"))
                .thenExecute(() -> {
                    saved[0] = v.latest();
                    StoryChat.wuxia.fell(v.person.player());
                }).thenExecuteAfter(PAST_OLD_DEADLINE, () -> {
                    v.person.choose(saved[0], Path.KIN.ordinal());
                    var aptitudes = v.latest();
                    v.expect(labels(aptitudes).size() == WuxiaRules.APTITUDES.size() + LATER, "过了三十秒去向点不了");
                    v.person.choose(aptitudes, APTITUDE_50);
                    v.expect(v.journey().getPath().equals(Path.KIN.key), "资质没有存下 " + v.journey());
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void bellAndContactsKeepTheirRoundsWhenYouStepAway(GameTestHelper test) {
        // 钟前的取向、两位当事人各自的选项：走远点一次只说太远，走近再点照样成立；一位的办完，另一位的说有了变化。
        var v = new Visit(test);
        v.arrive(CHOICE_LANE + 1).thenExecute(() -> {
            v.scene.ringBell();
            var paths = v.latest();
            afar(v, () -> v.person.choose(paths, Path.SWORD.ordinal()));
            v.expect(v.latest().equals(paths), "隔着老远就选了取向");
            v.meet(Path.SWORD);
            var fighter = v.latest();
            v.scene.talk(Contact.WITNESS);
            v.expect(!v.latest().equals(fighter), "船娘没列出选项");
            var witness = v.latest();
            v.scene.talk(Contact.FIGHTER);
            v.expect(v.latest().equals(fighter), "再问贺灯草换了一轮");
            afar(v, () -> v.person.choose(fighter, labels(fighter).indexOf(P + Fare.REFUND.act)));
            v.expect(v.journey().getMorality() == 0, "隔着老远退了证钱 " + v.journey());
            v.person.choose(fighter, labels(fighter).indexOf(P + Fare.REFUND.act));
            v.expect(v.journey().getMorality() == WuxiaRules.FARE, "走近再点没有退成 " + v.journey());
            v.person.player().setPos(v.scene.actor(Contact.WITNESS).position());
            v.person.choose(witness, labels(witness).indexOf(P + Fare.KEEP.act));
            v.expect(v.person.heard("screen.meridian_story.choice_changed"), "办完以后点船娘那一行没说有了变化");
            v.expect(v.journey().getMorality() == WuxiaRules.FARE, "同一笔证钱记了两次 " + v.journey());
            v.person.close();
        }).thenSucceed();
    }

    private static void afar(Visit v, Runnable click) {
        var player = v.person.player();
        var before = player.position();
        long told = tooFar(v.person);
        player.setPos(before.add(0, 20, 0));
        click.run();
        v.expect(tooFar(v.person) == told + 1, "走远了点没说太远");
        player.setPos(before);
    }

    private static long tooFar(StoryPlayer person) {
        return person.chat().stream().filter(line -> line.getContents() instanceof TranslatableContents text
                && text.getKey().equals("screen.meridian_story.choice_too_far")).count();
    }

    /** 敲钟叫人的专测：走来要几百刻，到 GATHER_HOLD 的上限再留余量。 */
    private static final int CALL_LIMIT = (int) WuxiaVillage.GATHER_HOLD + 600;
    private static final int CALL_LANE = 80;
    /** 钟四周铺平多大一片（格）：走来的人在岗位 24–48 格外的身后半圈生成。 */
    private static final int FIELD = 52;
    /** 平地上方清空几格：四下的树和坡不挡路、不挡视线。 */
    private static final int CLEAR = 8;
    /** 生成点离敲钟的人至少这么远才算「从远处走来」：TO_SPOT 最近 24 格，减去钟到岗位、人到钟的几格。 */
    private static final double FAR = 16;
    /** 站到岗位上算到位的误差（格）。 */
    private static final double ON_POST = 1.5;

    /** 钟边铺一大片平地、四周区块强制载入：假玩家不带实体更新的票，正式游戏里本人走近自会载入。 */
    private static void field(WuxiaScene scene) {
        var level = scene.player.level();
        var bell = scene.village.bell();
        int chunks = (FIELD >> 4) + 1;
        for (int dx = -chunks; dx <= chunks; dx++) {
            for (int dz = -chunks; dz <= chunks; dz++) {
                level.setChunkForced((bell.getX() >> 4) + dx, (bell.getZ() >> 4) + dz, true /* forced */);
            }
        }
        var grass = net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState();
        var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for (var pos : BlockPos.betweenClosed(bell.offset(-FIELD, -1, -FIELD), bell.offset(FIELD, -1, FIELD))) {
            if (pos.equals(bell.below())) {
                continue;
            }
            level.setBlock(pos, grass, net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
            for (int y = 1; y <= CLEAR; y++) {
                if (!pos.above(y).equals(bell)) {
                    level.setBlock(pos.above(y), air, net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    /** 本人站到钟西、正对着钟（三处岗位都在眼前）。 */
    private static void faceBell(WuxiaScene scene, BlockPos feet) {
        scene.move(feet);
        scene.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                Vec3.atCenterOf(scene.village.bell()));
    }

    /** 三人此刻：在不在场、走来走到哪一步、在不在撤。 */
    private static String walks(WuxiaScene scene) {
        var level = scene.player.level();
        var out = new java.util.ArrayList<String>();
        for (Contact contact : Contact.values()) {
            var id = scene.village.identity(contact);
            out.add(contact.key + "=" + (level.getEntity(id) != null) + "/" + scene.village.actor(level, contact)
                    .isPresent() + "/" + dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches.phase(id)
                    .map(Enum::name).orElse("-"));
        }
        return out.toString();
    }

    /** 每刻记下刚出现的当事人在哪、那一刻有没有哪名玩家看得见。 */
    private static void note(WuxiaScene scene, java.util.Map<Contact, String> starts) {
        var level = scene.player.level();
        for (Contact contact : Contact.values()) {
            if (starts.containsKey(contact)) {
                continue;
            }
            scene.village.actor(level, contact).ifPresent(actor -> {
                double far = actor.position().distanceTo(scene.player.position());
                boolean seen = dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.seen(level, actor.blockPosition());
                starts.put(contact, (seen ? "看得见" : "看不见") + (far >= FAR ? " 远 " : " 近 ")
                        + Math.round(far) + " 格 " + actor.blockPosition().toShortString());
            });
        }
    }

    // ---- 逐人：钟边三人登场没人看见、挨打还手（任务书 V012-G 三） ----

    @GameTest(maxTicks = CALL_LIMIT)
    public void castBellFighterFightsBackWhenStruck(GameTestHelper test) {
        castContact(test, CALL_LANE + 5, Contact.FIGHTER, "贺灯草");
    }

    @GameTest(maxTicks = CALL_LIMIT)
    public void castBellWitnessFightsBackWhenStruck(GameTestHelper test) {
        castContact(test, CALL_LANE + 6, Contact.WITNESS, "叶停桨");
    }

    @GameTest(maxTicks = CALL_LIMIT)
    public void castFerryClerkFightsBackWhenStruck(GameTestHelper test) {
        castContact(test, CALL_LANE + 7, Contact.CLERK, "渡口账房");
    }

    private static void castContact(GameTestHelper test, int lane, Contact contact, String who) {
        CastCheck.watch();
        var v = new Visit(test);
        v.arrive(lane).thenExecute(() -> {
            var mob = v.scene.actor(contact);
            CastCheck.spawnedUnseen(test, mob, who);
            CastCheck.hit(test, v.person.player(), mob, StoryReactions.WARDEN, who, () -> {
                v.person.close();
                test.succeed();
            });
        });
    }

    private static boolean posted(WuxiaScene scene) {
        var level = scene.player.level();
        for (Contact contact : Contact.values()) {
            var actor = scene.village.actor(level, contact);
            var post = scene.village.post(level, contact);
            if (actor.isEmpty() || post.isEmpty()
                    || actor.get().position().distanceTo(Vec3.atBottomCenterOf(post.get())) > ON_POST
                    || dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches.onTheWay(actor.get())) {
                return false;
            }
        }
        return true;
    }

    @GameTest(maxTicks = CALL_LIMIT)
    public void bellCallsItsContactsInFromOutOfSight(GameTestHelper test) {
        // 用户 12-15「不能直接刷新到玩家面前，需要从远处刷新然后走过来」：正对钟敲钟，三人从看不见的远处生成、
        // 走到岗位；走到以前钟不开场（不出字），到齐了才列取向；上限刻数内到齐。
        var v = new Visit(test);
        var starts = new java.util.EnumMap<Contact, String>(Contact.class);
        var rung = new long[1];
        // 敲钟前已有的选项（出身后那道「走哪条路」）：开场看的是敲钟后多出来的。
        long[] base = new long[1];
        v.bare(CALL_LANE).thenExecute(() -> field(v.scene)).thenIdle(SETTLE).thenExecute(() -> {
            faceBell(v.scene, v.scene.village.bell().west());
            base[0] = opened(v.person);
            v.scene.ringBell();
            rung[0] = test.getLevel().getGameTime();
            note(v.scene, starts);
            v.expect(!replied(v.person, "no_room"), "敲钟回了没地方：" + v.scene.roll());
            v.expect(opened(v.person) == base[0], "人还没走到，钟就开了场：敲钟前 " + base[0] + " 条选项，敲后 "
                    + v.person.offers(WuxiaRoad.ACTION).stream().map(WuxiaGameTest::labels).toList());
        }).thenWaitUntil(() -> {
            note(v.scene, starts);
            v.expect(posted(v.scene) && opened(v.person) > base[0],
                    "等三人走到岗位、钟开场：起点 " + starts + "，" + v.scene.roll());
        }).thenExecute(() -> {
            long took = test.getLevel().getGameTime() - rung[0];
            v.expect(starts.size() == Contact.values().length, "没记到三人的起点 " + starts);
            starts.forEach((contact, start) -> v.expect(start.startsWith("看不见 远"),
                    contact.key + " 不是从看不见的远处来的：" + start));
            v.expect(took < WuxiaVillage.GATHER_HOLD, "走了 " + took + " 刻，到了上限才站上去，不是走到的");
            v.expect(labels(v.latest()).equals(List.of(P + "path.sword", P + "path.kin", P + "path.debt", P + "later")),
                    "到齐后钟没列出三种取向 " + labels(v.latest()));
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = CALL_LIMIT)
    public void twoPlayersAtOneBellBothSeeTheContactsWalkIn(GameTestHelper test) {
        // 两人站在钟前、都看着钟：三人的起点两人都看不见；两人先后敲钟，人到齐后各自开场。
        var v = new Visit(test);
        var other = new StoryPlayer[1];
        var them = new Visit[1];
        var starts = new java.util.EnumMap<Contact, String>(Contact.class);
        // 敲钟前各自已有的选项（出身后那道「走哪条路」）：开场看的是敲钟后多出来的，不是有没有。
        long[] base = new long[2];
        v.bare(CALL_LANE + 1).thenExecute(() -> {
            field(v.scene);
            other[0] = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
            other[0].chooseOrigin(PhysiqueScene.ORDINARY);
        }).thenWaitUntil(() -> v.expect(StoryChat.wuxia.records.read(other[0].player()).isPresent(), "等待第二人"))
                .thenIdle(SETTLE).thenExecute(() -> {
                    them[0] = new Visit(test, other[0], v.scene.with(other[0].player()));
                    var bell = v.scene.village.bell();
                    faceBell(them[0].scene, bell.west(2).north(2));
                    faceBell(v.scene, bell.west());
                    // 前提：三人的岗位此刻有人看得见（不然照规矩当场站好，不必走来）。
                    var level = test.getLevel();
                    for (Contact contact : Contact.values()) {
                        var post = v.scene.village.post(level, contact).orElseThrow();
                        v.expect(HumanoidVisitors.seen(level, post), "前提不成立：两人都看不见 " + contact.key
                                + " 的岗位 " + post.toShortString() + "，本人 " + v.person.player().blockPosition()
                                .toShortString() + " 朝 " + v.person.player().getYRot() + "，已在场 "
                                + v.scene.village.actor(level, contact).map(m -> m.blockPosition().toShortString()));
                    }
                    base[0] = opened(v.person);
                    base[1] = opened(them[0].person);
                    var before = base[0] + "/" + base[1];
                    v.scene.ringBell();
                    note(v.scene, starts);
                    var afterMine = opened(v.person) + "/"
                            + opened(them[0].person) + " " + walks(v.scene);
                    them[0].scene.ringBell();
                    faceBell(them[0].scene, bell.west(2).north(2));
                    note(v.scene, starts);
                    v.expect(opened(v.person) == base[0]
                            && opened(them[0].person) == base[1], "人还没走到，钟就开了场：起点 " + starts
                            + "，" + v.scene.roll() + "；选项数（本人/另一人）敲钟前 " + before + "，本人敲后 " + afterMine
                            + "，另一人敲后 " + opened(v.person) + "/"
                            + opened(them[0].person) + " " + walks(v.scene) + "；本人选项 "
                            + v.person.offers(WuxiaRoad.ACTION).stream().map(WuxiaGameTest::labels).toList()
                            + "；另一人选项 " + them[0].person.offers(WuxiaRoad.ACTION).stream()
                            .map(WuxiaGameTest::labels).toList());
                }).thenWaitUntil(() -> {
                    note(v.scene, starts);
                    v.expect(posted(v.scene) && opened(v.person) > base[0]
                                    && opened(them[0].person) > base[1],
                            "等三人走到岗位、两边都开场：起点 " + starts + "，" + v.scene.roll());
                }).thenExecute(() -> {
                    v.expect(starts.size() == Contact.values().length, "没记到三人的起点 " + starts);
                    starts.forEach((contact, start) -> v.expect(start.startsWith("看不见"),
                            contact.key + " 的起点有人看得见：" + start));
                    v.person.close();
                    other[0].close();
                }).thenSucceed();
    }

    /**
     * 收到过的钟边选项条数（聊天记录只增不减）。出身后那道「走哪条路」和钟开场列的取向都是 path.* 选项，
     * 分不出来，所以开没开场只看敲钟后比敲钟前多没多。
     */
    private static long opened(StoryPlayer person) {
        return person.offers(WuxiaRoad.ACTION).size();
    }

    @GameTest(maxTicks = CALL_LIMIT)
    public void contactOffHerSpotWalksThereWhileWatched(GameTestHelper test) {
        // 叫在场的当事人到另一处（清江渡叫船娘这类）：离那处远、本人看着她和那处时，她一步步走过去，不当面挪；
        // 走到了才交给剧情（call 才给人）。
        var v = new Visit(test);
        var feet = new BlockPos[1];
        double[] nearest = {Double.MAX_VALUE};
        var problems = new java.util.ArrayList<String>();
        v.arrive(CALL_LANE + 3).thenExecute(() -> field(v.scene)).thenIdle(SETTLE).thenExecute(() -> {
            var level = test.getLevel();
            var player = v.person.player();
            var post = v.scene.village.post(level, Contact.WITNESS).orElseThrow();
            feet[0] = post.south(OFF_SPOT);
            v.scene.move(feet[0].south(WATCH_BACK));
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    Vec3.atCenterOf(post.south(OFF_SPOT / 2)));
            var mob = v.scene.village.actor(level, Contact.WITNESS).orElseThrow();
            v.expect(HumanoidVisitors.seen(level, mob.blockPosition()) && HumanoidVisitors.seen(level, feet[0]),
                    "前提不成立：本人看不见她或那一处");
            v.expect(v.scene.village.call(player, Contact.WITNESS, feet[0]).isEmpty(), "看着时一叫她就到了那一处");
            nearest[0] = mob.position().distanceTo(Vec3.atBottomCenterOf(feet[0]));
        }).thenWaitUntil(() -> {
            var level = test.getLevel();
            var mob = v.scene.village.actor(level, Contact.WITNESS).orElseThrow();
            double now = mob.position().distanceTo(Vec3.atBottomCenterOf(feet[0]));
            if (nearest[0] - now >= 2) {
                problems.add("一刻里挪近了 " + String.format("%.1f", nearest[0] - now) + " 格");
            }
            nearest[0] = Math.min(nearest[0], now);
            v.expect(!problems.isEmpty() || v.scene.village.call(v.person.player(), Contact.WITNESS, feet[0]).isPresent(),
                    "等她走到那一处：离 " + String.format("%.1f", now) + " 格");
        }).thenExecute(() -> {
            v.expect(problems.isEmpty(), "当面瞬移了：" + problems);
            var mob = v.scene.village.actor(test.getLevel(), Contact.WITNESS).orElseThrow();
            v.expect(mob.position().distanceTo(Vec3.atBottomCenterOf(feet[0])) <= ON_POST + 1,
                    "交给剧情时她没在那一处：" + mob.position() + " 那一处 " + feet[0].toShortString());
            v.person.close();
        }).thenSucceed();
    }

    private static final int OFF_SPOT = 10;
    private static final int WATCH_BACK = 6;

    @GameTest(maxTicks = CALL_LIMIT + WATCHED_EXTRA)
    public void bellWaitsWhileWatchedAndOpensOnceThePlayerLooksAway(GameTestHelper test) {
        // 钟边就是那块悬空的小台子、四周区块没有实体更新：走不来也找不到落脚点。一直盯着钟就一直不出现，
        // 过了上限也不当面冒出来（orch 12-16 20:14）；背过身那一刻人站到位、钟开场。
        var v = new Visit(test);
        var turned = new long[1];
        var starts = new java.util.EnumMap<Contact, String>(Contact.class);
        v.bare(CALL_LANE + 2).thenExecute(() -> {
            faceBell(v.scene, v.scene.village.bell().west());
            v.scene.ringBell();
        }).thenExecuteFor((int) WuxiaVillage.GATHER_HOLD + (int) HumanoidVisitors.ENTER_HOLD,
                () -> note(v.scene, starts)).thenExecute(() -> {
            // 岗位不在视野里的（身侧、身后）没人看见时当场站好是对的；只查有没有人在看得见的地方冒出来。
            starts.forEach((contact, start) -> v.expect(!start.startsWith("看得见"),
                    "一直盯着钟，" + contact + " 还是当面冒出来了：" + start));
            // 背过身去：脸朝钟的反方向。
            var me = v.person.player().getEyePosition();
            var bell = Vec3.atCenterOf(v.scene.village.bell());
            v.person.player().lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    me.add(me.subtract(bell)));
            turned[0] = test.getLevel().getGameTime();
        }).thenWaitUntil(() -> v.expect(v.scene.assembled() && !v.person.offers(WuxiaRoad.ACTION).isEmpty(),
                "背过身后等钟开场：" + v.scene.roll())).thenExecute(() -> {
                    long took = test.getLevel().getGameTime() - turned[0];
                    v.expect(took <= TURNED_WITHIN, "背过身 " + took + " 刻才开场");
                    v.person.close();
                }).thenSucceed();
    }

    private static final int WATCHED_EXTRA = 1200;
    private static final int TURNED_WITHIN = 200;

    @GameTest(maxTicks = LIMIT)
    public void twoPlayersAtOneBellKeepTheirOwnBooks(GameTestHelper test) {
        // 同一口钟、同一组当事人：寻亲的人退款，讨债的人扣钱，各记各的；前一人在擂上时后一人只能旁观。
        var v = new Visit(test);
        var other = new StoryPlayer[1];
        var second = new WuxiaScene[1];
        v.arrive(4).thenExecute(() -> {
            other[0] = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
            other[0].chooseOrigin(PhysiqueScene.ORDINARY);
        }).thenWaitUntil(() -> v.expect(StoryChat.wuxia.records.read(other[0].player()).isPresent(), "等待第二人"))
                .thenExecute(() -> {
                    v.meet(Path.KIN);
                    v.person.choose(v.latest(), 0);
                    var them = new Visit(test, other[0], v.scene.with(other[0].player()));
                    second[0] = them.scene;
                    them.meet(Path.DEBT);
                    v.expect(them.scene.actor(Contact.CLERK) == v.scene.actor(Contact.CLERK), "两人见到的不是同一位账房");
                    them.person.choose(them.latest(), 1);
                    v.expect(v.journey().getMorality() == Path.KIN.morality + WuxiaRules.FARE, "寻亲者的品德串了");
                    v.expect(them.journey().getMorality() == Path.DEBT.morality - WuxiaRules.FARE, "讨债者的品德串了");
                    v.expect(Band.of(them.journey().getMorality()) == Band.CROOKED, "扣钱后没进偏邪");
                    v.challenge();
                    them.scene.talk(Contact.FIGHTER);
                    them.person.choose(them.latest(), 0);
                    v.expect(replied(them.person, "refuse.busy"), "后来者没被告知已有人应约");
                    v.expect(!StoryChat.wuxia.bouts.active(them.id), "后来者也开了场");
                    v.person.close();
                })
                .thenWaitUntil(() -> v.expect(!StoryChat.wuxia.bouts.active(v.id), "离线没有收场"))
                .thenExecute(() -> {
                    // 前一步若已判负，同一刻里这一步仍会被执行：先断言，别空指针把整个测试服打崩。
                    v.expect(second[0] != null, "第二人没走到见当事人那一步");
                    var journey = StoryChat.wuxia.records.read(second[0].player).orElseThrow();
                    v.expect(journey.getMatchesCount() == 0, "前一人的擂约记到了后一人身上");
                    other[0].close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void theFifthSeatBoutTakesItsPunchIntervalFromTheKeepersGrowth(GameTestHelper test) {
        // 首胜难度随席主成长有界地涨：平常开场用的是他此刻那一档（没拨世界日，就是第 0 档）；
        // 把这名应约人遇到的成长等级钉到远超上限，开场用的是表里最后一档，两拳之间隔得更短。
        var v = new Visit(test);
        var server = test.getLevel().getServer();
        int base = SeatRules.defaults().tier(Master.HE_DENGCAO, 0).ticks(SeatRules.PUNCH_INTERVAL);
        int capped = StorySeats.cap(Master.HE_DENGCAO).ticks(SeatRules.PUNCH_INTERVAL);
        v.arrive(76).thenExecute(() -> {
            v.expect(capped < base, "最后一档的两拳间隔 " + capped + " 没有比第 0 档的 " + base + " 短");
            v.meet(Path.SWORD);
            StorySeats.pin(v.id, 1_000);
            v.expect(StorySeats.tier(server, Master.HE_DENGCAO, v.id).equals(StorySeats.cap(Master.HE_DENGCAO)),
                    "成长等级远超上限，用的却不是最后一档");
            v.challenge();
            var interval = StoryChat.wuxia.bouts.punchInterval(v.id);
            v.expect(interval.equals(Optional.of(capped)), "这一场的两拳间隔是 " + interval + "，最后一档是 " + capped);
            StorySeats.unpin(v.id);
            v.expect(StoryChat.wuxia.bouts.punchInterval(v.id).equals(Optional.of(capped)), "开场以后这一场又换了档");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void shieldCatchThenCounterTakesFifthSeat(GameTestHelper test) {
        // 先手抢攻不算；举原版盾挡下他一拳，再收盾还手才占第五席，重登后席位还在，他不再约这一场。
        var v = new Visit(test);
        var sequence = v.arrive(5).thenExecute(() -> {
            v.meet(Path.SWORD);
            v.challenge();
        }).thenExecuteAfter(SETTLE, () -> {
            v.scene.counter();
            var fighter = v.scene.actor(Contact.FIGHTER);
            v.expect(fighter.getLastHurtByMob() == v.person.player(), "抢攻那一下没有打中他");
        }).thenExecuteAfter(HURT_COOLDOWN, () -> {
            v.expect(StoryChat.wuxia.bouts.active(v.id) && v.journey().getSeat() == 0, "没格住先还手竟然赢了");
            v.scene.raiseShield();
            v.scene.punch();
            v.scene.counter();
        }).thenWaitUntil(() -> v.expect(v.journey().getSeat() == WuxiaRules.FIFTH_SEAT, "盾挡后还手没占第五席"))
                .thenExecute(() -> {
                    v.expect(v.lastMatch().orElseThrow().getOutcome().equals(Outcome.WON.key), "胜场没记下");
                    var fighter = v.scene.actor(Contact.FIGHTER);
                    v.expect(!dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.busy(fighter), "输了还追着应约人打");
                    v.expect(said(v.person, fighter, Component.translatable(P + "bout.won")), "胜后没说出画押的手");
                    v.person.close();
                });
        v.rejoin(sequence).thenExecute(() -> {
            v.expect(v.journey().getSeat() == WuxiaRules.FIFTH_SEAT, "重登后席位没了");
            v.scene.talk(Contact.FIGHTER);
            var offered = labels(v.latest());
            v.expect(!offered.contains(P + "challenge"), "占了席还约同一场 " + offered);
            v.expect(said(v.person, v.scene.actor(Contact.FIGHTER), Component.translatable(P + "seated")),
                    "占席后他没提往上的席位");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void guardCatchThenCounterTakesFifthSeat(GameTestHelper test) {
        // 凡人持普通铁剑起通用守式，接住他一拳再还手，同样算赢。
        var v = new Visit(test);
        v.arrive(6).thenExecute(() -> {
            v.meet(Path.KIN);
            v.person.player().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
            v.challenge();
            var guard = YunxiForms.cast(v.person.player(), YunxiForms.GUARD);
            v.expect(guard.hasBinding(), "通用守式没受理 " + guard);
        }).thenWaitUntil(() -> v.expect(TechniqueFabric.service().activeGuard(v.id).isPresent(), "等待守式成架"))
                .thenExecute(() -> {
                    // 守式只护得住它覆盖的部位：这一拳固定打正面胸口，免得抽到腿上算打实。
                    YunxiForms.incoming(v.person.player(), v.scene.actor(Contact.FIGHTER));
                    v.scene.lowerGuard();
                }).thenExecuteAfter(LOWERED, () -> v.scene.counter())
                .thenWaitUntil(() -> v.expect(v.journey().getSeat() == WuxiaRules.FIFTH_SEAT, "守式接拳后还手没占第五席"))
                .thenExecute(v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void cleanHitLosesAndRematchWaitsForNextDay(GameTestHelper test) {
        // 不设防站着，他头一拳打实即输；同日他不再应约，他记得上回怎么输的，到下一个在线日才给上擂选项。
        var v = new Visit(test);
        v.arrive(7).thenExecute(() -> {
            v.meet(Path.DEBT);
            v.challenge();
        }).thenWaitUntil(() -> v.expect(v.lastMatch().isPresent(), "等待他出拳"))
                .thenExecute(() -> {
                    v.expect(v.lastMatch().orElseThrow().getOutcome().equals(Outcome.STRUCK.key), "打实没有判输");
                    v.expect(v.journey().getSeat() == 0, "输了也占了席");
                    var fighter = v.scene.actor(Contact.FIGHTER);
                    v.expect(said(v.person, fighter, Component.translatable(P + "bout.struck")), "输后没说明怎么输的");
                    var refusal = StoryChat.wuxia.bouts.open(v.person.player(), fighter, v.scene.village);
                    v.expect(refusal.equals(Optional.of("tomorrow")), "同一在线日又能开场 " + refusal);
                    v.scene.talk(Contact.FIGHTER);
                    v.expect(said(v.person, fighter, Component.translatable(P + "recall.struck")), "再见面没提上回怎么输的");
                    v.expect(!labels(v.latest()).contains(P + "challenge"), "同日又给了上擂选项");
                    // 只把本人这场的日子往前挪一天，同服用例共用的时钟照常走。
                    StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> {
                        var moved = journey.getMatchesOrThrow(Contact.FIGHTER.key).toBuilder().setDay(day - 1).build();
                        return Optional.of(journey.toBuilder().putMatches(Contact.FIGHTER.key, moved).build());
                    });
                    v.challenge();
                    v.expect(replied(v.person, "begin"), "次日不能再约");
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = VILLAGE_RESTING)
    public void laidUpFighterTurnsTheBoutDownUntilHeMends(GameTestHelper test) {
        // 养伤的席主不接比试：本来约得了贺灯草的人来找他，他回绝一句、旁白交代大概还要等多久，不给上擂的选项，
        // 绕过聊天直接约也不开场，身上的东西没动；伤好以后同一天照常给选项、开场（当日那一场没被回绝占掉）。
        var v = new Visit(test);
        String he = StoryNotables.key(Contact.FIGHTER.key);
        v.arrive(RESTING_LANE).thenExecute(() -> {
            v.meet(Path.DEBT);
            int left = layUp(v, he);
            var fighter = v.scene.actor(Contact.FIGHTER);
            var carried = carried(v);
            v.scene.talk(Contact.FIGHTER);
            v.expect(said(v.person, fighter, Component.translatable(P + "refuse.resting")), "他在养伤，来约他没回绝");
            v.expect(wavedOff(fighter), "回绝时他没摆手 " + fighter.entityTags());
            v.expect(replied(v.person, "resting.wait." + JianghuRumors.wait(left)), "回绝以后没交代大概还要等多久");
            v.expect(!labels(v.latest()).contains(P + "challenge"), "养伤也给了上擂选项 " + labels(v.latest()));
            var refusal = StoryChat.wuxia.bouts.open(v.person.player(), fighter, v.scene.village);
            v.expect(refusal.equals(Optional.of("resting")), "养伤时直接约没被回绝 " + refusal);
            v.expect(!StoryChat.wuxia.bouts.active(v.id) && v.lastMatch().isEmpty(), "养伤也开了场");
            v.expect(carried.equals(carried(v)), "被回绝还动了身上的东西 " + carried(v));
            mend(v, he);
            v.challenge();
            v.expect(replied(v.person, "begin"), "伤好以后没开场");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void outsideHitInterruptsWithoutSeat(GameTestHelper test) {
        // 擂上有旁的伤害落到贺灯草身上，这场作罢，不占席，记作搅场。
        var v = new Visit(test);
        v.arrive(8).thenExecute(() -> {
            v.meet(Path.SWORD);
            v.challenge();
            var fighter = v.scene.actor(Contact.FIGHTER);
            var level = v.person.player().level();
            fighter.hurtServer(level, level.damageSources().magic(), 1.0F);
        }).thenWaitUntil(() -> v.expect(v.lastMatch().isPresent(), "搅场没有收场"))
                .thenExecute(() -> {
                    v.expect(v.lastMatch().orElseThrow().getOutcome().equals(Outcome.INTERRUPTED.key), "没记作搅场");
                    v.expect(v.journey().getSeat() == 0, "搅场也占了席");
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void aPlayerWhoBreaksUpABoutLosesTheFightersFavor(GameTestHelper test) {
        // 擂上打着，场外另一名玩家的箭落到贺灯草身上：这场作罢。他的账上记搅场的那名玩家好感 −20，应约的人不受牵连；
        // 上一条用例里没有主的伤害搅了场，谁的账都不记。
        var v = new Visit(test);
        var meddler = new Visit(test);
        v.arrive(72).thenExecute(() -> {
            v.meet(Path.SWORD);
            v.challenge();
            var fighter = v.scene.actor(Contact.FIGHTER);
            var level = v.person.player().level();
            var shot = EntityTypes.ARROW.create(level, EntitySpawnReason.COMMAND);
            shot.setOwner(meddler.person.player());
            fighter.hurtServer(level, level.damageSources().arrow(shot, meddler.person.player()), 1.0F);
        }).thenWaitUntil(() -> v.expect(v.lastMatch().isPresent(), "搅场没有收场"))
                .thenExecute(() -> {
                    var server = v.person.player().level().getServer();
                    String notable = StoryNotables.key(Contact.FIGHTER.key);
                    v.expect(v.lastMatch().orElseThrow().getOutcome().equals(Outcome.INTERRUPTED.key), "没记作搅场");
                    var blamed = Notables.relation(server, notable, meddler.id).orElseThrow();
                    v.expect(blamed.getFavor() == -20 && !blamed.getGrudge() && blamed.getPlayerWins() == 0,
                            "搅场的人账上不对 " + blamed);
                    var spared = Notables.relation(server, notable, v.id).orElseThrow();
                    v.expect(spared.getFavor() == 0 && spared.getPlayerWins() == 0 && spared.getPlayerLosses() == 0,
                            "应约的人被牵连 " + spared);
                    meddler.person.close();
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void steppingOffTheRingYields(GameTestHelper test) {
        // 擂上格住了他一拳，却先跳下台：算自己退出，下台以后再打他也不算还手。
        var v = new Visit(test);
        v.arrive(9).thenExecute(() -> {
            v.meet(Path.SWORD);
            v.challenge();
            v.scene.raiseShield();
            v.scene.punch();
            v.scene.move(v.scene.village.bell().west());
        }).thenExecuteAfter(SETTLE, () -> {
            v.scene.counter();
            v.expect(v.lastMatch().map(WuxiaMatch::getOutcome).equals(Optional.of(Outcome.LEFT.key)),
                    "下台没算退出 " + v.lastMatch());
            v.expect(v.journey().getSeat() == 0, "下台后的一下也占了席");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void killedClerkStaysGoneUntilEveryoneLeaves(GameTestHelper test) {
        // 钟边的账房被打死：再敲钟也不原地再生，身上不掉东西；人都走开再回来敲钟，他才回来。
        var v = new Visit(test);
        var first = new java.util.UUID[1];
        v.arrive(60).thenExecute(() -> {
            v.scene.ringBell();
            v.expect(v.scene.assembled(), "钟边三人没有站齐");
            var clerk = v.scene.actor(Contact.CLERK);
            first[0] = clerk.getUUID();
            clerk.kill(v.person.player().level());
        }).thenExecuteAfter(40, () -> {
            var level = v.person.player().level();
            v.scene.ringBell();
            v.expect(level.getEntity(first[0]) == null, "账房被打死后敲钟又原地再生");
            var dropped = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(v.scene.village.bell()).inflate(16)).stream()
                    .map(item -> item.getItem().toString()).toList();
            v.expect(dropped.isEmpty(), "账房死了掉东西：" + dropped);
            v.scene.move(v.scene.village.bell().east(96));
        }).thenExecuteAfter(60, () -> v.scene.ringBell())
                .thenWaitUntil(BackgroundWait.until(test, () -> v.expect(v.scene.assembled(),
                        "人都走开再回来，账房没回到钟边：" + v.scene.roll())))
                .thenExecute(v.person::close).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void bellContactsWearTheirSkins(GameTestHelper test) {
        // 钟边三人各穿自己的皮肤，存档读回不丢；旧档里没穿的补上；旁边的普通村民不受影响，不认识的人物 ID 不收。
        var v = new Visit(test);
        v.arrive(10).thenExecute(() -> {
            var level = v.person.player().level();
            var bystander = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            var spot = Vec3.atBottomCenterOf(v.scene.village.bell().east(2));
            bystander.snapTo(spot.x, spot.y, spot.z, 0, 0);
            level.addFreshEntity(bystander);
            v.scene.ringBell();
            v.expect(v.scene.assembled(), "钟边三人没有站齐");
            for (Contact contact : Contact.values()) {
                String worn = v.scene.actor(contact).getAttached(StorySkins.SKIN);
                v.expect(contact.key.equals(worn), contact.key + " 穿的是 " + worn);
            }
            v.expect(!bystander.hasAttached(StorySkins.SKIN), "普通村民也穿上了剧情皮肤");

            var saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            v.scene.actor(Contact.CLERK).saveWithoutId(saved);
            var copy = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            copy.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved.buildResult()));
            v.expect(Contact.CLERK.key.equals(copy.getAttached(StorySkins.SKIN)), "存档读回后皮肤丢了");

            var witness = v.scene.actor(Contact.WITNESS);
            witness.removeAttached(StorySkins.SKIN);
            v.expect(v.scene.village.gather(v.person.player(), id -> false) == WuxiaVillage.Gathering.READY,
                    "钟边三人没有重新站齐");
            v.expect(Contact.WITNESS.key.equals(witness.getAttached(StorySkins.SKIN)), "旧档里的当事人没补上皮肤");
            v.expect(!bystander.hasAttached(StorySkins.SKIN), "补皮肤时连普通村民也穿上了");

            boolean rejected = false;
            try {
                StorySkins.dress(bystander, "nobody");
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            v.expect(rejected && !bystander.hasAttached(StorySkins.SKIN), "不认识的人物 ID 也穿上了");
            bystander.discard();
            v.person.close();
        }).thenSucceed();
    }
}
