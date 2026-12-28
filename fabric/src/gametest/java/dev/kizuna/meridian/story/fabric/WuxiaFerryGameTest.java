package dev.kizuna.meridian.story.fabric;

import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.labels;
import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.replied;
import static dev.kizuna.meridian.story.fabric.WuxiaGameTest.said;

import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.story.fabric.WuxiaGameTest.Visit;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.JianghuRumors;
import dev.kizuna.meridian.story.server.SeatRules;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Fact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import dev.kizuna.meridian.story.server.WuxiaRules.Outcome;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.taunts.fabric.BubblePayload;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;

/**
 * 一份抄件，两条查法：问渡交出抄件、说清江渡在哪；事件 8 的提及让船娘多引见一回贺灯草；约下船娘以后她先从钟边走开，
 * 本人到了清江渡她才在那边现身。第四席叶停桨在石阶上沿阶退步，劈空后急追会被她抄身侧，等她退到水边站定再打中才算赢；
 * 认船钉和石阶胜场说的是同一件事，只推进一次；抄件那一行要先确认船何时漏才看得出；重登不重复，丢了凭原案补认，旧抄件作废；
 * 选址时码头的江面一侧对准水面。清江渡一个世界一处，石阶同一时间只开一场：三个石阶用例各占一批。
 */
public final class WuxiaFerryGameTest {
    private static final int LIMIT = 1800;
    /** 先认船钉、回钟边、再约石阶的长用例。 */
    private static final int LONG = 3600;
    private static final int LANE = 10;
    private static final int SETTLE = 2;
    private static final String P = WuxiaRoad.PREFIX;
    private static final String STEPS_WIN = "meridian_story_test:ferry_steps_win";
    private static final String FERRY_RESTING = "meridian_story_test:ferry_resting";
    private static final String STEPS_HASTE = "meridian_story_test:ferry_steps_haste";
    private static final String STEPS_GROWN = "meridian_story_test:ferry_steps_grown";
    private static final String STEPS_NAILS = "meridian_story_test:ferry_steps_nails";
    /** 选址用例另起一块：江面在 y −40（码头模板深 32 格，放得进超平坦世界），水深三格，南岸垫高到 y −37。 */
    private static final BlockPos SHORE_AT = new BlockPos(23_600, -40, 21_000);
    private static final int SHORE_HALF = 32;
    private static final int SHORE_WATER = 24;
    private static final int SHORE_LAND = 48;
    private static final int SHORE_DEPTH = 3;
    /** 选位接管用例：一处远在测试区外、没人去过的位置。 */
    private static final BlockPos FAR_SHORE = new BlockPos(60_000, -40, 60_000);
    /** 看码头江面的用例：另一处远在测试区外的位置。 */
    private static final BlockPos RIVER_SHORE = new BlockPos(64_000, -40, 52_000);
    /** 模板里江面这一侧的进深（石阶入水那一行以北），和栈桥头外、原先浮着残船的那几行。 */
    private static final int RIVER_ROWS = 20;
    private static final int OUTER_ROWS = 7;
    private static final int RIVER_LEVEL = 21;
    /** 区块没载入时多推几刻，确认不铺也不生成区块。 */
    private static final int IDLE = 20;

    private static GameTestSequence arrive(Visit v, int lane) {
        return v.arrive(LANE + lane).thenExecute(() -> v.scene.ferry());
    }

    private static void pick(Visit v, String key) {
        var offer = v.latest();
        int index = labels(offer).indexOf(P + key);
        v.expect(index >= 0, "没有给「" + key + "」选项 " + labels(offer));
        v.person.choose(offer, index);
    }

    /** 直接把本人放到这一席：照老档的样子只写席次，席次存档按折算补齐。 */
    static void seat(Visit v, int seat) {
        StoryChat.wuxia.records.change(v.person.player(), (journey, day) ->
                Optional.of(WuxiaRules.ladder(journey.toBuilder().setSeat(seat).clearLadder().build())));
    }

    private static int copies(Visit v) {
        int count = 0;
        for (var stack : v.person.player().getInventory().getNonEquipmentItems()) {
            if (WuxiaCopy.serial(stack, v.id) > 0) {
                count++;
            }
        }
        return count;
    }

    /** 从背包里取出本人的抄件（不论新旧）。 */
    private static ItemStack takeCopy(Visit v) {
        var inventory = v.person.player().getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (WuxiaCopy.serial(inventory.getItem(slot), v.id) > 0) {
                return inventory.removeItemNoUpdate(slot);
            }
        }
        throw new IllegalStateException("背包里没有抄件");
    }

    /** 贺灯草说过几回这句。 */
    private static long count(Visit v, String key) {
        var fighter = v.scene.actor(Contact.FIGHTER);
        var line = Component.translatable(P + key);
        return v.person.packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                .filter(bubble -> bubble.entityId() == fighter.getId() && bubble.line().equals(line)).count();
    }

    private static Optional<Mob> witness(Visit v) {
        return v.scene.village.actor(v.person.player().level(), Contact.WITNESS);
    }

    private static void ask(Visit v) {
        v.expect(witness(v).isPresent(), "问渡时她不在钟边：" + whereabouts(v));
        v.scene.talk(Contact.WITNESS);
        pick(v, "ask_ferry");
        v.expect(v.journey().getFerry().getAsked(), "问渡没入档");
    }

    private static void go(Visit v, BlockPos local) {
        v.scene.move(v.scene.ferry().at(local));
        // 她的落脚处（甲板/石阶第一级）在身后：照正式规矩没人看得见就当场站好，用例不必等她从远处走来；
        // 走来那条路由钟边的敲钟专测管。之后要动手的步骤各自 lookAt。
        StoryChat.wuxia.visits.errand(v.id).ifPresent(errand -> {
            var feet = net.minecraft.world.phys.Vec3.atCenterOf(v.scene.ferry().at(
                    errand == WuxiaFerryVisits.Errand.NAILS ? QingjiangFerry.DECK : QingjiangFerry.STEPS.getFirst()));
            var me = v.person.player().getEyePosition();
            v.person.player().lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    me.add(me.subtract(feet)));
        });
    }

    /** 约下她以后：她从钟边走开，回话里带着清江渡的方向。 */
    private static void booked(Visit v, String reply) {
        v.expect(replied(v.person, reply), "约下以后没交代去哪 " + reply + "，收到的回话 " + replies(v)
                + "，上回收场 " + StoryChat.wuxia.visits.ending(v.id));
        v.expect(witness(v).isEmpty(), "约下以后她还站在钟边（" + reply + "）：" + state(v));
    }

    /** 本人最近收到的几条带键的回话，断言失败时看实际回了什么。 */
    private static List<String> replies(Visit v) {
        var keys = v.person.chat().stream().map(message -> message.getContents())
                .filter(TranslatableContents.class::isInstance).map(text -> ((TranslatableContents) text).getKey())
                .toList();
        return keys.subList(Math.max(0, keys.size() - 6), keys.size());
    }

    /** 她此刻的底细：在哪、标签、在不在撤、走来走到哪一步、在不在挨打反应里，查约下后为什么没走开。 */
    private static String state(Visit v) {
        var level = v.person.player().level();
        var identity = v.scene.village.identity(Contact.WITNESS);
        if (!(level.getEntity(identity) instanceof Mob mob)) {
            return whereabouts(v);
        }
        return whereabouts(v) + "，撤 " + dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.withdrawing(mob)
                + "，忙 " + dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.busy(mob)
                + "，走来 " + dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches.phase(identity)
                + "，看得见 " + dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.seen(level, mob.blockPosition())
                + "，实体在跑 " + level.isPositionEntityTicking(mob.blockPosition())
                + "，约 " + StoryChat.wuxia.visits.errand(v.id) + "，标签 " + mob.entityTags();
    }

    /** 回钟边卡在哪：她的底细、岗位在哪有没有人看、钟边在不在跑、上回怎么收场、是不是还挂在等回岗的单子上。 */
    private static String homeState(Visit v) {
        var level = v.person.player().level();
        var player = v.person.player();
        var post = v.scene.village.post(level, Contact.WITNESS);
        return state(v) + "；岗位 " + post.map(BlockPos::toShortString) + " 有人看 "
                + post.map(feet -> dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.seen(level, feet))
                + "，钟边实体在跑 " + level.isPositionEntityTicking(v.scene.village.bell())
                + "，钟在 " + v.scene.village.present(level)
                + "，等回岗 " + StoryChat.wuxia.visits.homing(v.scene.village.identity(Contact.WITNESS))
                + "，上回收场 " + StoryChat.wuxia.visits.ending(v.id)
                + "，本人 " + player.blockPosition().toShortString() + " 朝 " + Math.round(player.getYRot());
    }

    /** 约第四席：只约下，人到石阶上才开场。 */
    private static void challenge(Visit v) {
        v.expect(witness(v).isPresent(), "约战时她不在钟边：" + whereabouts(v));
        v.scene.talk(Contact.WITNESS);
        var offered = labels(v.latest());
        v.expect(offered.getFirst().equals(P + "ferry_challenge"), "第五席没拿到约第四席的选项 " + offered);
        pick(v, "ferry_challenge");
        v.expect(!StoryChat.wuxia.ferryBouts.active(v.id), "还没到清江渡就开了场");
        booked(v, "ferry.booked");
    }

    /** 走到清江渡码头平台：她在亭下现身，踏上石阶即开场。 */
    private static GameTestSequence toSteps(Visit v, GameTestSequence sequence) {
        return sequence.thenExecute(() -> go(v, QingjiangFerry.TOP))
                .thenWaitUntil(() -> v.expect(StoryChat.wuxia.ferryBouts.active(v.id), "到了石阶上没开场：她"
                        + whereabouts(v) + "，约的是 " + StoryChat.wuxia.visits.errand(v.id) + "，上回收场 "
                        + StoryChat.wuxia.visits.ending(v.id) + " 现在 " + v.person.player().level().getGameTime()
                        + "，别处有场 "
                        + StoryChat.wuxia.ferryBouts.anyActive() + "，本人在 " + v.person.player().blockPosition()
                        + " 石阶上 " + v.scene.ferry().onStair(v.person.player())))
                .thenExecute(() -> v.expect(replied(v.person, "ferry.begin")
                        && v.scene.ferry().onStair(v.scene.actor(Contact.WITNESS)), "开场时她不在石阶上"));
    }

    private static boolean at(Visit v, int step) {
        return StoryChat.wuxia.ferryBouts.step(v.id).equals(Optional.of(step))
                && StoryChat.wuxia.ferryBouts.settled(v.id);
    }

    /** 一级一级逼她退到水边站定：每回走到她上一级，等她退下去站稳再走。 */
    private static GameTestSequence driveToWater(Visit v, GameTestSequence sequence) {
        var steps = QingjiangFerry.STEPS;
        for (int step = 0; step < steps.size() - 1; step++) {
            BlockPos from = step == 0 ? QingjiangFerry.BRINK : steps.get(step - 1);
            int next = step + 1;
            sequence = sequence.thenExecute(() -> go(v, from))
                    .thenWaitUntil(() -> v.expect(at(v, next), "她没退到第 " + next + " 级站定"));
        }
        return sequence.thenExecute(() -> go(v, steps.get(steps.size() - 2)));
    }

    /** 她这会儿在哪：没载入、已移除（及原因）、或在哪一格；断言失败时带上，查她为什么不在。 */
    private static String whereabouts(Visit v) {
        var entity = v.person.player().level().getEntity(v.scene.village.identity(Contact.WITNESS));
        if (entity == null) {
            return "不在已载入的世界里";
        }
        if (entity.isRemoved()) {
            return "已移除：" + entity.getRemovalReason();
        }
        return "在 " + entity.blockPosition() + "，存活 " + entity.isAlive();
    }

    /** 同去认船钉：上她的小舢板，走到木桶跟前，等她开口。 */
    private static GameTestSequence nails(Visit v, GameTestSequence sequence) {
        return sequence.thenWaitUntil(() -> v.expect(witness(v).isPresent(), "认船钉前她不在钟边：" + whereabouts(v)))
                .thenExecute(() -> {
            v.scene.talk(Contact.WITNESS);
            pick(v, "nails");
            booked(v, "nails.go");
            go(v, QingjiangFerry.ABOARD);
        }).thenWaitUntil(() -> v.expect(WuxiaRules.knows(v.journey(), Fact.LEAK), "到了木桶跟前她没认船钉"));
    }

    /** 办完以后回钟边：她不在清江渡了，钟边一载入她就回到岗位。 */
    private static GameTestSequence home(Visit v, GameTestSequence sequence) {
        return sequence.thenWaitUntil(() -> v.expect(!StoryChat.wuxia.visits.away(
                        v.scene.village.identity(Contact.WITNESS)), "她还在清江渡"))
                .thenExecute(() -> {
                    // 回钟边背朝西站：她和岗位都不在眼前，照正式规矩当场回到岗位；当面走回去由人形的回岗专测管。
                    v.scene.move(v.scene.village.bell().west());
                    v.person.player().lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                            net.minecraft.world.phys.Vec3.atCenterOf(v.scene.village.bell().west(8)));
                })
                .thenWaitUntil(() -> v.expect(witness(v).filter(mob -> v.scene.village.post(
                        v.person.player().level(), Contact.WITNESS).orElseThrow()
                        .closerToCenterThan(mob.position(), 2)).isPresent(), "她没回到钟边：" + homeState(v)));
    }

    /** 逐人（任务书 V012-G 三）：清江渡上陪你认船钉的船娘，在渡口挨打照样还手，不是站着。 */
    @GameTest(maxTicks = LIMIT)
    public void castBoatwomanAtTheFerryFightsBackWhenStruck(GameTestHelper test) {
        CastCheck.watch();
        var v = new Visit(test);
        nails(v, arrive(v, 15).thenExecute(() -> {
            v.meet(Path.SWORD);
            ask(v);
        })).thenExecute(() -> {
            var mob = v.scene.actor(Contact.WITNESS);
            v.person.player().lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    mob.getEyePosition());
            CastCheck.hit(test, v.person.player(), mob, StoryReactions.WARDEN, "清江渡船娘", () -> {
                v.person.close();
                test.succeed();
            });
        });
    }

    private static Optional<String> lastFerryMatch(Visit v) {
        return WuxiaRules.lastMatch(v.journey(), Contact.WITNESS).map(match -> match.getOutcome());
    }

    @GameTest(maxTicks = LIMIT)
    public void askingTheFerryHandsTheCopyAndPointsToQingjiang(GameTestHelper test) {
        // 任一取向的人都能主动问渡：只问一次，拿到本人名下的抄件，听她说清江渡在哪；清江渡的石阶、小舢板的木桶都在。
        var v = new Visit(test);
        arrive(v, 0).thenExecute(() -> {
            v.meet(Path.SWORD);
            ask(v);
            var journey = v.journey();
            v.expect(journey.getFerry().getCopySerial() == 1 && copies(v) == 1, "抄件没交到手上 " + journey);
            v.expect(WuxiaRules.introductionsLeft(journey) == 1, "问渡后没有一回引见");
            v.expect(said(v.person, v.scene.actor(Contact.WITNESS), Component.translatable(P + "ferry.asked")),
                    "船娘没讲沉船的事");
            v.expect(replied(v.person, "ferry.where") && replied(v.person, "reply.asked"), "没说清江渡在哪");
            var ferry = v.scene.ferry();
            var level = v.person.player().level();
            for (var step : QingjiangFerry.STEPS) {
                v.expect(level.getBlockState(ferry.at(step).below()).isSolid()
                        && level.getBlockState(ferry.at(step)).isAir(), "石阶站位不能落脚 " + step);
            }
            v.expect(level.getBlockState(ferry.at(QingjiangFerry.NAILS)).is(Blocks.BARREL), "小舢板上没有木桶");
            v.expect(level.getBlockState(ferry.at(QingjiangFerry.DECK)).isAir()
                    && level.getBlockState(ferry.at(QingjiangFerry.DECK).below()).isSolid(), "小舢板甲板不能落脚");
            v.scene.talk(Contact.WITNESS);
            var offered = labels(v.latest());
            v.expect(!offered.contains(P + "ask_ferry") && offered.contains(P + "introduce")
                    && offered.contains(P + "nails") && !offered.contains(P + "reclaim"), "问过渡以后的选项 " + offered);
            v.expect(!StoryChat.wuxia.records.change(v.person.player(), (j, day) -> WuxiaRules.askFerry(j)),
                    "同一人问了两次渡");
            v.expect(copies(v) == 1, "又发了一份抄件");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void youthReferralAddsOneIntroductionAndNamesTheFatherOnce(GameTestHelper test) {
        // 事件 8 的少年提过父亲问案：没问渡也能请船娘引见一回，贺灯草这回顺带说起那少年的父亲；
        // 再问渡多一回引见，他只说「听过了」，画押的手只推进一次，父亲只提一次。
        var v = new Visit(test);
        arrive(v, 1).thenExecute(() -> {
            v.meet(Path.KIN);
            v.expect(StoryChat.wuxia.referDebt(v.person.player()), "少年的提及没入档");
            v.expect(!StoryChat.wuxia.referDebt(v.person.player()), "少年的提及记了两次");
            v.scene.talk(Contact.WITNESS);
            var offered = labels(v.latest());
            v.expect(offered.contains(P + "introduce") && offered.contains(P + "ask_ferry"), "事件 8 以后的选项 " + offered);
            pick(v, "introduce");
            var fighter = v.scene.actor(Contact.FIGHTER);
            v.expect(said(v.person, fighter, Component.translatable(P + "intro.hand")), "贺灯草没指出那只手");
            v.expect(count(v, "intro.father") == 1, "贺灯草没提那少年的父亲");
            v.expect(WuxiaRules.knows(v.journey(), Fact.SIGNER_HAND), "画押的手没确认");
            v.expect(WuxiaRules.introductionsLeft(v.journey()) == 0, "引见没用掉");
            ask(v);
            v.scene.talk(Contact.WITNESS);
            pick(v, "introduce");
            v.expect(said(v.person, fighter, Component.translatable(P + "intro.again")), "第二回引见没说听过了");
            v.expect(count(v, "intro.father") == 1, "父亲提了两次");
            var journey = v.journey();
            v.expect(journey.getFerry().getFactsList().equals(List.of(Fact.SIGNER_HAND.key))
                    && journey.getFerry().getIntroduced() == 2, "两回引见推进了两次 " + journey.getFerry());
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = STEPS_WIN)
    public void fourthSeatWinsOnlyAfterSheSettlesAtTheWater(GameTestHelper test) {
        // 约下以后她先去清江渡；本人走到码头平台踏上石阶才开场。她被逼近就退一级，退到水边站定以后亲手打中才算赢：
        // 占第四席，她亲口说出船离岸前就漏了，不记品德；这件事听过以后不再给认船钉的选项。收场后她回钟边。
        var v = new Visit(test);
        int[] morality = new int[1];
        var sequence = arrive(v, 2).thenExecute(() -> {
            v.meet(Path.SWORD);
            ask(v);
            seat(v, WuxiaRules.FIFTH_SEAT);
            morality[0] = v.journey().getMorality();
            challenge(v);
        });
        sequence = driveToWater(v, toSteps(v, sequence)).thenExecute(() -> {
            v.expect(v.journey().getSeat() == WuxiaRules.FIFTH_SEAT, "还没出手就占了席");
            v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.YE_TINGJIANG) == 0, "没胜就给了卷");
            v.scene.strikeWitness();
        }).thenWaitUntil(() -> v.expect(v.journey().getSeat() == WuxiaRules.FOURTH_SEAT, "站定后打中她没占第四席"))
                .thenExecute(() -> {
                    var journey = v.journey();
                    v.expect(lastFerryMatch(v).equals(Optional.of(Outcome.WON.key)), "胜场没记下");
                    v.expect(WuxiaRules.knows(journey, Fact.LEAK), "她没说出船何时漏");
                    v.expect(journey.getMorality() == morality[0], "按约赢擂动了品德");
                    var witness = v.scene.actor(Contact.WITNESS);
                    v.expect(!dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.busy(witness), "输了还追着应约人打");
                    v.expect(said(v.person, witness, Component.translatable(P + "ferry.bout.won"))
                            && said(v.person, witness, Component.translatable(P + "ferry.account")), "胜后没说亲历");
                    v.expect(replied(v.person, "leak.compare"), "没提醒拿抄件对一对");
                    v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.YE_TINGJIANG) == 1
                            && said(v.person, witness, Component.translatable(P + "gift.ye_tingjiang.say")),
                            "胜后她没给那一卷");
                    // 给方向：她说第三席在白苇馆、从石阶往哪走多远；白苇馆在这时定下（超平坦没有布局，退到她那口钟西边）。
                    var pointed = WuxiaHallGameTest.spoke(v, witness, "ferry.next_seat");
                    v.expect(pointed.isPresent(), "胜后她没指第三席在哪");
                    var where = ((TranslatableContents) pointed.get().getContents()).getArgs()[0].toString();
                    v.expect(where.contains("步"), "第三席的方向没写步数 " + where);
                    v.expect(WuxiaHall.GROUND.center(test.getLevel()).isPresent(), "白苇馆的院子没定下");
                    var refusal = StoryChat.wuxia.visits.open(v.person.player(), witness, v.scene.village,
                            WuxiaFerryVisits.Errand.NAILS);
                    v.expect(refusal.equals(Optional.of("nails.known")), "石阶上听过还能去认船钉 " + refusal);
                });
        home(v, sequence).thenExecute(() -> {
            v.scene.talk(Contact.WITNESS);
            var offered = labels(v.latest());
            v.expect(!offered.contains(P + "nails") && !offered.contains(P + "ferry_challenge")
                    && !offered.contains(P + WuxiaGifts.ASK), "胜后还给认船钉、约战或讨教 " + offered);
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = STEPS_GROWN)
    public void theFourthSeatBoutTakesItsTimingsFromTheKeepersGrowth(GameTestHelper test) {
        // 把这名应约人遇到的成长等级钉到远超上限：石阶上开场用的是表里最后一档，
        // 算追得太急的时限更长，她贴身出桨隔得更短。
        var v = new Visit(test);
        var cap = StorySeats.cap(Master.YE_TINGJIANG);
        var base = SeatRules.defaults().tier(Master.YE_TINGJIANG, 0);
        StorySeats.pin(v.id, 1_000);
        var sequence = arrive(v, 13).thenExecute(() -> {
            v.expect(cap.ticks(SeatRules.HASTE) > base.ticks(SeatRules.HASTE)
                    && cap.ticks(SeatRules.STRIKE_INTERVAL) < base.ticks(SeatRules.STRIKE_INTERVAL),
                    "最后一档没有比第 0 档更紧 " + cap + " / " + base);
            v.meet(Path.SWORD);
            ask(v);
            seat(v, WuxiaRules.FIFTH_SEAT);
            challenge(v);
        });
        toSteps(v, sequence).thenExecute(() -> {
            var bouts = StoryChat.wuxia.ferryBouts;
            v.expect(bouts.haste(v.id).equals(Optional.of(cap.ticks(SeatRules.HASTE)))
                    && bouts.strikeInterval(v.id).equals(Optional.of(cap.ticks(SeatRules.STRIKE_INTERVAL))),
                    "这一场用的不是最后一档：追急 " + bouts.haste(v.id) + "，出桨 " + bouts.strikeInterval(v.id));
            StorySeats.unpin(v.id);
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = STEPS_HASTE)
    public void chasingTooHardOpensTheFlankAndLoses(GameTestHelper test) {
        // 负对照：她退步那一拍出手劈空，伤害不落；紧跟着再追一下，身侧让给她，她一桨打实算输，不占席，同日不再应约。
        var v = new Visit(test);
        float[] health = new float[1];
        var sequence = arrive(v, 3).thenExecute(() -> {
            v.meet(Path.DEBT);
            seat(v, WuxiaRules.FIFTH_SEAT);
            challenge(v);
        });
        toSteps(v, sequence).thenExecute(() -> go(v, QingjiangFerry.BRINK))
                .thenWaitUntil(() -> v.expect(StoryChat.wuxia.ferryBouts.step(v.id).equals(Optional.of(1))
                        && !StoryChat.wuxia.ferryBouts.settled(v.id), "逼近后她没退步"))
                .thenExecute(() -> {
                    health[0] = v.scene.actor(Contact.WITNESS).getHealth();
                    go(v, QingjiangFerry.STEPS.getFirst());
                    v.scene.strikeWitness();
                    v.expect(v.scene.actor(Contact.WITNESS).getLastHurtByMob() == null, "退步那一拍打中了她");
                })
                .thenWaitUntil(() -> v.expect(replied(v.person, "ferry.whiff"), "劈空没交代"))
                .thenExecuteAfter(SETTLE, () -> {
                    v.expect(StoryChat.wuxia.ferryBouts.active(v.id) && v.journey().getSeat() == WuxiaRules.FIFTH_SEAT,
                            "劈空一下就收场了");
                    go(v, QingjiangFerry.STEPS.get(1));
                    v.scene.strikeWitness();
                })
                .thenWaitUntil(() -> v.expect(lastFerryMatch(v).isPresent(), "急追以后没收场"))
                .thenExecute(() -> {
                    v.expect(lastFerryMatch(v).equals(Optional.of(Outcome.STRUCK.key)), "急追挨打没判输 " + lastFerryMatch(v));
                    v.expect(replied(v.person, "ferry.flank"), "没交代身侧让了出来");
                    v.expect(v.journey().getSeat() == WuxiaRules.FIFTH_SEAT, "输了也挪了席");
                    var witness = v.scene.actor(Contact.WITNESS);
                    v.expect(witness.getHealth() == health[0], "劈空的两下伤到了她");
                    v.expect(said(v.person, witness, Component.translatable(P + "ferry.bout.struck")), "输后没说怎么输的");
                    var refusal = StoryChat.wuxia.ferryBouts.open(v.person.player(), witness, v.scene.village);
                    v.expect(refusal.equals(Optional.of("ferry.tomorrow")), "同日又能约第四席 " + refusal);
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT, environment = FERRY_RESTING)
    public void laidUpWitnessTurnsTheBoutDownUntilSheMends(GameTestHelper test) {
        // 养伤的席主不接比试：坐着第五席的人来约，她回绝一句、旁白交代大概还要等多久，不给约第四席的选项，
        // 绕过聊天直接约也不约下、她不离开钟边，身上的东西没动；伤好以后同一天照常约下（当日那一场没被回绝占掉）。
        var v = new Visit(test);
        String ye = StoryNotables.key(Contact.WITNESS.key);
        arrive(v, 14).thenExecute(() -> {
            v.meet(Path.KIN);
            seat(v, WuxiaRules.FIFTH_SEAT);
            int left = WuxiaGameTest.layUp(v, ye);
            var witness = v.scene.actor(Contact.WITNESS);
            var carried = WuxiaGameTest.carried(v);
            v.scene.talk(Contact.WITNESS);
            v.expect(said(v.person, witness, Component.translatable(P + "refuse.ferry.resting")), "她在养伤，来约她没回绝");
            v.expect(WuxiaGameTest.wavedOff(witness), "回绝时她没摆手 " + witness.entityTags());
            v.expect(replied(v.person, "resting.wait." + JianghuRumors.wait(left)), "回绝以后没交代大概还要等多久");
            v.expect(!labels(v.latest()).contains(P + "ferry_challenge"), "养伤也给了约第四席的选项 " + labels(v.latest()));
            var refusal = StoryChat.wuxia.ferryBouts.open(v.person.player(), witness, v.scene.village);
            v.expect(refusal.equals(Optional.of("ferry.resting")), "养伤时直接约没被回绝 " + refusal);
            v.expect(!StoryChat.wuxia.visits.active(v.id) && witness(v).isPresent(), "养伤也把她约走了");
            v.expect(carried.equals(WuxiaGameTest.carried(v)), "被回绝还动了身上的东西 " + WuxiaGameTest.carried(v));
            WuxiaGameTest.mend(v, ye);
            challenge(v);
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void fourthSeatRefusesWithoutTheFifth(GameTestHelper test) {
        // 负对照：没占第五席的人见不到约战选项，绕过聊天直接约也被拒，她不离开钟边。
        var v = new Visit(test);
        arrive(v, 4).thenExecute(() -> {
            v.meet(Path.KIN);
            v.scene.talk(Contact.WITNESS);
            v.expect(!labels(v.latest()).contains(P + "ferry_challenge"), "未入榜也给了约第四席的选项");
            var witness = v.scene.actor(Contact.WITNESS);
            var refusal = StoryChat.wuxia.ferryBouts.open(v.person.player(), witness, v.scene.village);
            v.expect(refusal.equals(Optional.of("ferry.unseated")), "未入榜直接约没被拒 " + refusal);
            v.expect(!StoryChat.wuxia.visits.active(v.id) && witness(v).isPresent(), "未入榜也把她约走了");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void copyLineShowsOnlyAfterTheNails(GameTestHelper test) {
        // 抄件第三页那一行墨色不同；没确认船何时漏时翻读看不出毛病。请船娘同去认船钉：她先去清江渡，本人上了她的小舢板、
        // 走到木桶跟前她才说；再翻抄件，认出被调换的是第五行。她过一会儿回钟边。
        var v = new Visit(test);
        var sequence = arrive(v, 5).thenExecute(() -> {
            v.meet(Path.SWORD);
            ask(v);
            var copy = takeCopy(v);
            var book = copy.get(DataComponents.WRITTEN_BOOK_CONTENT);
            v.expect(book.title().raw().isEmpty()
                    && copy.getHoverName().equals(Component.translatable(P + "copy.title")),
                    "抄件的显示名没走翻译键 " + copy.getHoverName());
            var pages = book.pages();
            var page = pages.get(WuxiaCopy.ALTERED_PAGE - 1).raw();
            var altered = page.getSiblings().stream().filter(part -> part.getContents() instanceof TranslatableContents
                    text && text.getKey().equals(P + "copy.page.3.altered")).findFirst();
            v.expect(altered.isPresent() && altered.get().getStyle().getColor() != null
                    && altered.get().getStyle().getColor().getValue() == WuxiaCopy.NEW_INK, "改过的那一行墨色没区别 " + page);
            v.scene.read(copy);
            v.expect(!WuxiaRules.knows(v.journey(), Fact.ALTERED_LINE) && !replied(v.person, "copy.altered"),
                    "没确认船何时漏就看出了改过的行");
        });
        sequence = nails(v, sequence).thenExecute(() -> {
            var witness = v.scene.actor(Contact.WITNESS);
            v.expect(v.scene.ferry().at(QingjiangFerry.DECK).closerToCenterThan(witness.position(), 1.5),
                    "她没在小舢板上");
            v.expect(said(v.person, witness, Component.translatable(P + "nails.account")), "没说船钉的撬痕");
            int favor = Notables.relation(v.test.getLevel().getServer(), StoryNotables.key(Contact.WITNESS.key), v.id)
                    .orElseThrow().getFavor();
            v.expect(favor == StoryNotables.NAILS_FAVOR, "同去认过船钉以后叶停桨对这名玩家的好感是 " + favor);
            v.expect(replied(v.person, "leak.compare"), "没提醒对抄件");
            v.scene.read(v.person.player().getMainHandItem());
            v.expect(WuxiaRules.knows(v.journey(), Fact.ALTERED_LINE) && replied(v.person, "copy.altered"),
                    "对过船钉再读抄件没认出改过的那一行");
            var facts = List.of(Fact.LEAK.key, Fact.ALTERED_LINE.key);
            v.expect(v.journey().getFerry().getFactsList().equals(facts), "案情 " + v.journey().getFerry());
        });
        home(v, sequence).thenExecute(() -> v.person.close()).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void handFromTheRingIsNotHeardAgainAtTheVillage(GameTestHelper test) {
        // 擂台一条：盾挡后还手胜贺灯草，他说出扶他画押的手；村口一条：问渡后由船娘引见他，只说听过了，不再推进。
        var v = new Visit(test);
        arrive(v, 6).thenExecute(() -> {
            v.meet(Path.SWORD);
            v.challenge();
        }).thenExecuteAfter(SETTLE, () -> {
            v.scene.raiseShield();
            v.scene.punch();
            v.scene.counter();
        }).thenWaitUntil(() -> v.expect(v.journey().getSeat() == WuxiaRules.FIFTH_SEAT, "盾挡后还手没占第五席"))
                .thenExecute(() -> {
                    v.expect(v.journey().getFerry().getFactsList().equals(List.of(Fact.SIGNER_HAND.key)),
                            "擂上胜后没记下画押的手 " + v.journey().getFerry());
                    ask(v);
                    v.scene.talk(Contact.WITNESS);
                    var offered = labels(v.latest());
                    v.expect(offered.getFirst().equals(P + "ferry_challenge"), "第五席没拿到约第四席的选项 " + offered);
                    pick(v, "introduce");
                    var fighter = v.scene.actor(Contact.FIGHTER);
                    v.expect(said(v.person, fighter, Component.translatable(P + "intro.again")), "引见时没说听过了");
                    v.expect(!said(v.person, fighter, Component.translatable(P + "intro.hand")), "村口又讲了一遍");
                    var ferry = v.journey().getFerry();
                    v.expect(ferry.getFactsList().equals(List.of(Fact.SIGNER_HAND.key)) && ferry.getIntroduced() == 1,
                            "同一件事推进了两次 " + ferry);
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LONG, environment = STEPS_NAILS)
    public void leakFromTheNailsIsNotHeardAgainOnTheSteps(GameTestHelper test) {
        // 村口一条先认船钉，确认船离岸前就漏；回钟边再约她到石阶上胜她，她只说「同你说过」，这件事不再推进，第四席照常占。
        var v = new Visit(test);
        var sequence = home(v, nails(v, arrive(v, 7).thenExecute(() -> {
            v.meet(Path.DEBT);
            ask(v);
        }))).thenExecute(() -> {
            seat(v, WuxiaRules.FIFTH_SEAT);
            challenge(v);
        });
        driveToWater(v, toSteps(v, sequence)).thenExecute(() -> v.scene.strikeWitness())
                .thenWaitUntil(() -> v.expect(v.journey().getSeat() == WuxiaRules.FOURTH_SEAT, "认过船钉以后胜不了第四席"))
                .thenExecute(() -> {
                    var witness = v.scene.actor(Contact.WITNESS);
                    v.expect(said(v.person, witness, Component.translatable(P + "ferry.account.again")), "没说同你说过");
                    v.expect(!said(v.person, witness, Component.translatable(P + "ferry.account")), "石阶上又讲了一遍");
                    v.expect(v.journey().getFerry().getFactsList().equals(List.of(Fact.LEAK.key)),
                            "同一件事推进了两次 " + v.journey().getFerry());
                    v.person.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void seatedOldSaveAsksYeForHerVolumeOnce(GameTestHelper test) {
        // 老档：早已坐上第四席，却是赠卷以前胜的。钟边找她说话多一个「讨教」，点了她给一卷、记下；
        // 没入榜的没有这一项；讨过以后不再给，重登以后也不再给。
        var v = new Visit(test);
        var sequence = arrive(v, 12).thenExecute(() -> {
            v.meet(Path.SWORD);
            v.scene.talk(Contact.WITNESS);
            v.expect(!labels(v.latest()).contains(P + WuxiaGifts.ASK), "没胜过她也能讨教");
            seat(v, WuxiaRules.FOURTH_SEAT);
            v.scene.talk(Contact.WITNESS);
            pick(v, WuxiaGifts.ASK);
            v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.YE_TINGJIANG) == 1
                    && v.journey().getGiftsList().equals(List.of(Master.YE_TINGJIANG.key)), "讨教没给卷");
            v.scene.talk(Contact.WITNESS);
            v.expect(!labels(v.latest()).contains(P + WuxiaGifts.ASK), "讨过了还给讨教");
            v.person.close();
        });
        v.rejoin(sequence).thenExecute(() -> {
            v.expect(StoryScrollChecks.count(v.person.player(), StoryScrolls.YE_TINGJIANG) == 1, "重登以后卷数不对");
            v.scene.talk(Contact.WITNESS);
            v.expect(!labels(v.latest()).contains(P + WuxiaGifts.ASK), "重登以后又给讨教");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void relogKeepsTheFerryCaseWithoutRepeats(GameTestHelper test) {
        // 问渡、认船钉、对抄件以后在清江渡下线：她回钟边；重登后案情、抄件序号和清江渡原点都不变，
        // 不再给问渡、认船钉或补认，读抄件也不再推进。
        var v = new Visit(test);
        BlockPos[] origin = new BlockPos[1];
        WuxiaJourney[] before = new WuxiaJourney[1];
        var sequence = nails(v, arrive(v, 8).thenExecute(() -> {
            v.meet(Path.KIN);
            ask(v);
            origin[0] = v.scene.ferry().origin();
        })).thenExecute(() -> {
            v.scene.read(takeCopy(v));
            v.expect(WuxiaRules.knows(v.journey(), Fact.ALTERED_LINE), "对抄件没推进");
            before[0] = v.journey();
            v.person.close();
            v.expect(!StoryChat.wuxia.visits.away(v.scene.village.identity(Contact.WITNESS)), "下线以后她还留在清江渡");
        });
        v.rejoin(sequence).thenExecute(() -> {
            var journey = v.journey();
            v.expect(journey.getFerry().equals(before[0].getFerry()), "重登后渡口旧案变了 " + journey.getFerry());
            v.expect(copies(v) == 1, "重登后抄件份数 " + copies(v));
            v.expect(QingjiangFerry.get(v.person.player().level()).site().orElseThrow().origin().equals(origin[0]),
                    "重登后清江渡换了地方");
            v.scene.read(v.person.player().getMainHandItem());
            v.expect(v.journey().getFerry().equals(before[0].getFerry()), "重登后读抄件又推进了");
            v.scene.talk(Contact.WITNESS);
            var offered = labels(v.latest());
            v.expect(!offered.contains(P + "ask_ferry") && !offered.contains(P + "nails")
                    && !offered.contains(P + "reclaim") && offered.contains(P + "introduce"),
                    "重登后的选项 " + offered);
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void lostCopyIsReissuedAndTheOldOneIsVoid(GameTestHelper test) {
        // 抄件丢了凭原案补认：只有身上没有有效抄件才给补认，序号加一；找回的旧抄件作废，确认过船何时漏也推进不了。
        var v = new Visit(test);
        arrive(v, 9).thenExecute(() -> {
            v.meet(Path.SWORD);
            ask(v);
            var old = takeCopy(v);
            v.expect(copies(v) == 0, "抄件没取出来");
            v.scene.talk(Contact.WITNESS);
            pick(v, "reclaim");
            v.expect(v.journey().getFerry().getCopySerial() == 2 && copies(v) == 1, "补认没给新抄件 " + v.journey());
            v.expect(said(v.person, v.scene.actor(Contact.WITNESS), Component.translatable(P + "copy.reissued")),
                    "补认没回话");
            v.scene.talk(Contact.WITNESS);
            v.expect(!labels(v.latest()).contains(P + "reclaim"), "带着新抄件还给补认");
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> WuxiaRules.learn(journey, Fact.LEAK));
            var fresh = takeCopy(v);
            v.scene.read(old);
            v.expect(replied(v.person, "copy.void"), "旧抄件没说作废");
            v.expect(!WuxiaRules.knows(v.journey(), Fact.ALTERED_LINE), "作废的旧抄件推进了案情");
            v.scene.read(fresh);
            v.expect(WuxiaRules.knows(v.journey(), Fact.ALTERED_LINE), "补认的新抄件推进不了");
            v.person.player().setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            v.person.close();
        }).thenSucceed();
    }

    /** 直接记下一件案情（另一条线已经测过怎么听到）。 */
    private static void learn(Visit v, Fact fact) {
        StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> WuxiaRules.learn(journey, fact));
    }

    /** 本人收到过几回这条旁白。 */
    private static long told(Visit v, String key) {
        return v.person.chat().stream().filter(message -> message.getContents() instanceof TranslatableContents text
                && text.getKey().equals(P + key)).count();
    }

    @GameTest(maxTicks = LIMIT)
    public void caseRestsOnceWhenTheThirdFactLinesUp(GameTestHelper test) {
        // 村口一条先走：认过船钉（这里直接记下）、读出改过的那一行，只对上两件，不收口；再由船娘引见贺灯草说出那只手，
        // 三件齐了：旁白说一句此事尚未了结，另起一行（未完待续）。之后再读抄件、再看钟都不重复这一句。
        var v = new Visit(test);
        arrive(v, 10).thenExecute(() -> {
            v.meet(Path.SWORD);
            ask(v);
            learn(v, Fact.LEAK);
            var copy = takeCopy(v);
            v.scene.read(copy);
            v.expect(WuxiaRules.knows(v.journey(), Fact.ALTERED_LINE) && replied(v.person, "copy.altered"),
                    "认过船钉读抄件没认出那一行");
            v.expect(told(v, "case.rest") == 0 && told(v, "to_be_continued") == 0, "只对上两件就收口了");
            v.scene.talk(Contact.WITNESS);
            pick(v, "introduce");
            v.expect(said(v.person, v.scene.actor(Contact.FIGHTER), Component.translatable(P + "intro.hand")),
                    "引见时没说那只手");
            v.expect(WuxiaRules.caseRested(v.journey()), "三件没对齐 " + v.journey().getFerry());
            v.expect(told(v, "case.rest") == 1 && told(v, "to_be_continued") == 1, "三件齐了没收口");
            v.scene.read(copy);
            v.scene.ringBell();
            v.expect(replied(v.person, "next.fare") && !replied(v.person, "next.rest.third"), "没处置证钱看钟没指去证钱");
            v.expect(told(v, "case.rest") == 1 && told(v, "to_be_continued") == 1, "收口说了两遍");
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void fourthSeatPointsToTheHallAndRestsTheCaseOnce(GameTestHelper test) {
        // 坐上第四席、抄件还没对：看钟指去白苇馆找第三席，另指回抄件，不标未完待续；问渡读出改过的那一行，三件齐了收口一回；
        // 再看钟：仍指去白苇馆，不再指抄件，也不再标（未完待续）——榜往上还有路走。船娘那里不再给约战，也不卡别的选项。
        var v = new Visit(test);
        arrive(v, 11).thenExecute(() -> {
            v.meet(Path.SWORD);
            StoryChat.wuxia.records.change(v.person.player(), (journey, day) -> WuxiaRules.settle(journey, Fare.KEEP));
            seat(v, WuxiaRules.FOURTH_SEAT);
            learn(v, Fact.SIGNER_HAND);
            learn(v, Fact.LEAK);
            v.scene.ringBell();
            v.expect(told(v, "next.hall") == 1 && told(v, "next.case") == 1
                    && told(v, "to_be_continued") == 0, "第四席看钟没指去白苇馆或没指回抄件");
            ask(v);
            v.scene.read(takeCopy(v));
            v.expect(told(v, "case.rest") == 1 && told(v, "to_be_continued") == 1, "读出那一行补齐三件没收口");
            v.scene.ringBell();
            v.expect(told(v, "next.hall") == 2 && told(v, "next.case") == 1 && told(v, "to_be_continued") == 1,
                    "案情齐了以后第四席看钟还指抄件或又标了未完待续");
            v.scene.talk(Contact.WITNESS);
            var offered = labels(v.latest());
            v.expect(!offered.contains(P + "ferry_challenge") && !offered.contains(P + "nails")
                    && offered.contains(P + "introduce"), "收口后的选项 " + offered);
            v.person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void shoreSearchFacesTheWater(GameTestHelper test) {
        // 选址：一段南岸，北边三格深的江面、南边垫高的干地。从江面上出发，码头转成岸上朝南，石阶入水那一行落在最后一行水上；
        // 负对照：只认水岸时从内陆平地出发找不到地方。
        var level = test.getLevel();
        int water = SHORE_AT.getY();
        int ground = water + 3;
        for (int x = -SHORE_HALF; x <= SHORE_HALF; x++) {
            for (int z = -SHORE_WATER; z <= SHORE_LAND; z++) {
                var column = SHORE_AT.offset(x, 0, z);
                level.getChunkAt(column);
                for (int y = water - SHORE_DEPTH; y <= ground + 4; y++) {
                    var pos = new BlockPos(column.getX(), y, column.getZ());
                    var state = Blocks.AIR.defaultBlockState();
                    if (y == water - SHORE_DEPTH) {
                        state = Blocks.STONE.defaultBlockState();
                    } else if (z <= 0 && y <= water) {
                        state = Blocks.WATER.defaultBlockState();
                    } else if (z > 0 && y < ground) {
                        state = Blocks.DIRT.defaultBlockState();
                    } else if (z > 0 && y == ground) {
                        state = Blocks.GRASS_BLOCK.defaultBlockState();
                    }
                    level.setBlockAndUpdate(pos, state);
                }
            }
        }
        var found = QingjiangFerry.search(level, SHORE_AT.north(SHORE_WATER / 2), true /* shoreOnly */);
        test.assertTrue(found.isPresent(), "南岸边找不到地方");
        var site = found.get();
        test.assertTrue(site.rotation() == Rotation.NONE, "码头没转成岸上朝南 " + site.rotation());
        var line = site.at(new BlockPos(22, 0, 20));
        test.assertTrue(line.getZ() == SHORE_AT.getZ(), "石阶没对准水岸线 " + line);
        test.assertTrue(site.origin().getY() == water - 21, "江面高度没对上 " + site.origin());
        var inland = QingjiangFerry.search(level, SHORE_AT.south(SHORE_LAND - 8), true /* shoreOnly */);
        test.assertTrue(inland.isEmpty(), "内陆平地也当成了水岸 " + inland);
        test.succeed();
    }

    @GameTest(maxTicks = LIMIT)
    public void riverAtThePierHasNoHoleAndNoWreck(GameTestHelper test) {
        // 码头模板整块落，空气也写进世界：江面这一侧水面以下一格空气都不能有，外侧几行不能有浮着的红树木残船，
        // 半空不能有吊着的木桶和没有墙的墙牌。放下的当刻就看，水还来不及流动，坑不会被旁边的水盖住。
        var level = test.getLevel();
        var site = QingjiangFerry.aligned(RIVER_SHORE, RIVER_SHORE.getY(), Rotation.NONE);
        new QingjiangFerry().placeNow(level, site);
        int holes = 0;
        int dry = 0;
        int wreck = 0;
        for (int x = 0; x < QingjiangFerry.PIER_WIDTH; x++) {
            for (int z = 0; z < RIVER_ROWS; z++) {
                for (int y = 0; y <= RIVER_LEVEL; y++) {
                    holes += level.getBlockState(site.at(new BlockPos(x, y, z))).isAir() ? 1 : 0;
                }
                if (z >= OUTER_ROWS) {
                    continue;
                }
                var surface = site.at(new BlockPos(x, RIVER_LEVEL, z));
                var state = level.getBlockState(surface);
                dry += state.isAir() || state.is(Blocks.WATER) && !state.getFluidState().isSource() ? 1 : 0;
                for (int y = RIVER_LEVEL; y < RIVER_LEVEL + 6; y++) {
                    var id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(
                            level.getBlockState(site.at(new BlockPos(x, y, z))).getBlock());
                    wreck += id.getPath().startsWith("mangrove") ? 1 : 0;
                }
            }
        }
        test.assertTrue(holes == 0 && dry == 0 && wreck == 0,
                "江里空气 " + holes + " 格，江面缺水 " + dry + " 格，残船 " + wreck + " 块");
        for (var loose : List.of(new BlockPos(43, 29, 31), new BlockPos(43, 30, 31), new BlockPos(43, 31, 31),
                new BlockPos(13, 26, 31))) {
            test.assertTrue(level.getBlockState(site.at(loose)).isAir(),
                    "悬空件还在 " + loose.toShortString() + " " + level.getBlockState(site.at(loose)));
        }
        test.succeed();
    }

    @GameTest(maxTicks = LIMIT)
    public void chosenSiteIsBuiltOnlyWhereChunksAreLoaded(GameTestHelper test) {
        // 选位与放下分开：换上一个选位（以后的江湖布局就是这样接管），它给出远处一个位置就记下，只问一次；
        // 那几块区块没载入时不铺，也不为它生成区块；载入以后逐块铺完，转向照选位给的。
        var level = test.getLevel();
        var far = QingjiangFerry.aligned(FAR_SHORE, FAR_SHORE.getY(), Rotation.CLOCKWISE_90);
        var ferry = new QingjiangFerry();
        int[] asked = new int[1];
        QingjiangFerry.Chooser layout = (ignored, attempt) -> {
            asked[0]++;
            return Optional.of(far);
        };
        var bounds = far.bounds();
        var first = new net.minecraft.world.level.ChunkPos(bounds.minX() >> 4, bounds.minZ() >> 4);
        test.startSequence()
                .thenExecute(() -> ferry.advance(level, layout))
                .thenExecuteFor(IDLE, () -> ferry.advance(level, layout))
                // 动土前查新地要等后台读盘；没查完就让区块载入，会把这里当成有人来过的地，换到别处去。
                .thenWaitUntil(BackgroundWait.until(test, () -> {
                    ferry.advance(level, layout);
                    test.assertTrue(ferry.began(), "区块没载入时新地一直没查完");
                }))
                .thenExecute(() -> {
                    test.assertTrue(ferry.planned().equals(Optional.of(far)), "选位给的位置没记下 " + ferry.planned());
                    test.assertTrue(asked[0] == 1, "定下位置以后还在问选位 " + asked[0]);
                    test.assertTrue(ferry.site().isEmpty(), "区块没载入就算铺完了");
                    test.assertTrue(level.getChunkSource().getChunkNow(first.x(), first.z()) == null,
                            "为铺设生成了区块");
                    forced(level, bounds, true);
                })
                .thenWaitUntil(BackgroundWait.until(test, () -> {
                    ferry.advance(level, layout);
                    test.assertTrue(ferry.site().isPresent(), "区块载入以后没铺完，现在定在 " + ferry.planned());
                }))
                .thenExecute(() -> {
                    var site = ferry.site().orElseThrow();
                    test.assertTrue(site.rotation() == Rotation.CLOCKWISE_90, "转向不是选位给的 " + site.rotation());
                    test.assertTrue(level.getBlockState(site.at(QingjiangFerry.NAILS)).is(Blocks.BARREL),
                            "转向以后小舢板的木桶不在锚点上");
                    for (var step : QingjiangFerry.STEPS) {
                        test.assertTrue(level.getBlockState(site.at(step)).isAir()
                                && level.getBlockState(site.at(step).below()).isSolid(), "转向以后石阶站位不对 " + step);
                    }
                    forced(level, bounds, false);
                })
                .thenSucceed();
    }

    private static void forced(net.minecraft.server.level.ServerLevel level,
                               net.minecraft.world.level.levelgen.structure.BoundingBox bounds, boolean forced) {
        for (int x = bounds.minX() >> 4; x <= bounds.maxX() >> 4; x++) {
            for (int z = bounds.minZ() >> 4; z <= bounds.maxZ() >> 4; z++) {
                level.setChunkForced(x, z, forced);
            }
        }
    }
}
