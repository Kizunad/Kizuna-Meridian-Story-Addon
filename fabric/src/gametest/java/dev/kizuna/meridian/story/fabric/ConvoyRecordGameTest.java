package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.api.ConvoyRecord;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import java.util.function.UnaryOperator;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.SignBlockEntity;

/** 给镖局仓用的旧账入口：追几拨、派没派出去、护过镖没有；销案只销没动身的，牌子跟着摘。 */
public final class ConvoyRecordGameTest {
    private static final int LIMIT = 1200;
    /** 追兵排在很久以后，用例里不会真来。 */
    private static final long LATER = 1_000_000_000L;

    private static GameTestSequence ready(GameTestHelper test, StoryPlayer person) {
        return PhysiqueGameTest.choose(test, person, PhysiqueScene.ORDINARY)
                .thenWaitUntil(() -> test.assertTrue(ConvoyRecord.of(person.player()).isPresent(), "等待剧情进度"));
    }

    /** 直接写一案旧档：案子怎么走到这一步归镖车那边的用例管。 */
    private static String past(GameTestHelper test, StoryPlayer person, BlockPos site, String kind,
                               UnaryOperator<RoadsideCase.Builder> shape) {
        var store = new StoryStore();
        store.ready(person.player(), PhysiqueScene.ORDINARY);
        String[] id = new String[1];
        boolean written = store.change(person.player(), view -> {
            var road = view.progress().getRoadside();
            var c = shape.apply(MountainEncounters.scene(person.player(), road, kind, site)).build();
            id[0] = c.getActor();
            return view.progress().toBuilder().setRoadside(road.toBuilder().putMountainHistory(id[0], c)).build();
        });
        test.assertTrue(written, "旧档没写进去");
        return id[0];
    }

    private static UnaryOperator<RoadsideCase.Builder> wanted(int parties, long ticket) {
        return c -> c.setWarrants(parties).setReturnParty(EscortCart.WARRANT).setReturnAt(LATER).setTicket(ticket);
    }

    @GameTest(maxTicks = LIMIT)
    public void pardonCallsOffTheRestAndTakesTheNoticeDown(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            var level = test.getLevel();
            BlockPos center = test.absolutePos(new BlockPos(3, 1, 3));
            BlockPos fork = center.offset(RoadVenue.FORK.rotate(Rotation.CLOCKWISE_90));
            BlockPos other = center.offset(RoadVenue.FORK);
            for (BlockPos at : new BlockPos[] {fork, other}) {
                level.setBlockAndUpdate(at.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(at, Blocks.OAK_SIGN.defaultBlockState());
            }
            ((SignBlockEntity) level.getBlockEntity(fork)).updateText(
                    text -> text.setMessage(0, Component.translatable(ConvoyRecordDesk.NOTICE)), true);
            String id = past(test, person, center, EscortCart.KIND, wanted(2, 0));
            int morality = StoryEncounters.morality(player);

            var before = ConvoyRecord.of(player).orElseThrow();
            test.assertTrue(before.wanted() && !before.rescued() && before.pursuits().size() == 1
                    && before.pursuits().getFirst().equals(new ConvoyRecord.Pursuit(id, 2, false)), "读到 " + before);
            test.assertFalse(ConvoyRecord.pardon(player, "nobody"), "没有的案子也销了");
            test.assertTrue(ConvoyRecord.pardon(player, id), "没销掉");
            test.assertFalse(ConvoyRecord.pardon(player, id), "同一案销了两次");
            test.assertFalse(ConvoyRecord.of(player).orElseThrow().wanted(), "销了案还在追");
            test.assertTrue(StoryEncounters.morality(player) == morality, "销案动了品德");
            test.assertTrue(level.getBlockState(fork).isAir(), "赏格牌还在");
            test.assertTrue(level.getBlockState(other).is(Blocks.OAK_SIGN), "别人的牌子也摘了");
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void departedPartyCannotBeCalledBack(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            String id = past(test, person, player.blockPosition(), EscortCart.KIND, wanted(1, 7));
            test.assertTrue(ConvoyRecord.of(player).orElseThrow().pursuits().getFirst().departed(), "没认出已经动身");
            test.assertFalse(ConvoyRecord.pardon(player, id), "已经动身的也拦了回来");
            test.assertTrue(ConvoyRecord.of(player).orElseThrow().wanted(), "没销成却不追了");
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void rescueIsRememberedAfterTheFavorIsSpent(GameTestHelper test) {
        var person = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        ready(test, person).thenExecute(() -> {
            var player = person.player();
            BlockPos here = player.blockPosition();
            test.assertTrue(ConvoyRecord.of(player).orElseThrow().equals(
                    new ConvoyRecord.Standing(java.util.List.of(), false)), "没碰过镖车就有旧账");
            past(test, person, here, VillageRing.KIND, c -> c.setPayment("award"));
            test.assertFalse(ConvoyRecord.of(player).orElseThrow().rescued(), "擂台的赏银算成了护镖");
            // escort_favor 已经用掉（没有置位），谢银还记着。
            past(test, person, here, EscortCart.KIND, c -> c.setPayment("award"));
            test.assertTrue(ConvoyRecord.of(player).orElseThrow().rescued(), "护过镖却不记得");
            person.close();
        }).thenSucceed();
    }
}
