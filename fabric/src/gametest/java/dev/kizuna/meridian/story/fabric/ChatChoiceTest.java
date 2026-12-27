package dev.kizuna.meridian.story.fabric;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import dev.kizuna.meridian.story.fabric.StoryPlayer.Invitation;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.ChatFormatting;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;

public final class ChatChoiceTest {
    private static final int TIMEOUT = 800;
    private static final int LONG_AFTER = 6_000;
    private static final int LONG_TIMEOUT = LONG_AFTER + TIMEOUT;
    private static final int FAR = 20;
    private static final String EXPIRED = "screen.meridian_story.expired";

    @GameTest(maxTicks = TIMEOUT)
    public void onlyInvitedPlayerCanClickChatChoice(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test));
        var neighbor = StoryPlayer.join(test, StoryPlayer.offered(test));
        var actor = test.spawn(EntityTypes.VILLAGER, 1, 1, 1);
        actor.setNoAi(true /* noAi */);
        var sequence = StoryGameTest.chosen(test, owner);
        sequence.thenExecute(neighbor::chooseOrigin)
                .thenWaitUntil(() -> test.assertTrue(neighbor.state().getChapter().equals("visitors"), "等待邻人接线"))
                .thenExecute(() -> {
                    for (var listener : List.of(owner, neighbor)) {
                        listener.player().setPos(actor.position());
                        StoryGameTest.use(listener, actor);
                    }
                    var invitation = owner.offers().getLast();
                    neighbor.choose(invitation);
                    test.assertTrue(neighbor.state().getEnding().isEmpty(), "旁人点别人的聊天按钮竟结了章");
                    lastReply(test, neighbor, EXPIRED);
                    owner.choose(invitation);
                    test.assertTrue(owner.state().getEnding().equals("declined"), "本人未能选择");
                    lastReply(test, owner, "chat.meridian_story.agreed");
                    test.assertTrue(owner.heard("screen.meridian_story.choice_echo"), "有效选项没有回显动作");
                    owner.choose(invitation);
                    lastReply(test, owner, "screen.meridian_story.choice_repeated");
                    neighbor.choose(neighbor.offers().getLast());
                    test.assertTrue(neighbor.state().getEnding().equals("declined"), "别人的按钮耗掉了自己的邀请");
                    owner.close();
                    neighbor.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = LONG_TIMEOUT, environment = "meridian_story_test:chat_expiry")
    public void choicesStayOpenWhileTheMatterStands(GameTestHelper test) {
        // 选项跟着事走，不跟着钟走：列出来以后过 6000 刻，人还在、这一步没变，点了照样成立；重说沿用同一轮。
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test));
        test.onEachTick(owner::tickConnection);
        var actor = villager(test, 1);
        var first = new Invitation[1];
        StoryGameTest.chosen(test, owner).thenExecute(() -> first[0] = ask(owner, actor))
                .thenExecuteAfter(LONG_AFTER, () -> {
                    owner.player().setPos(actor.position());
                    owner.choose(first[0]);
                    lastReply(test, owner, "chat.meridian_story.agreed");
                    test.assertTrue(owner.state().getEnding().equals("declined"), "过了六千刻再点没有成立");
                    owner.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void retellingKeepsTheRoundAndLaterEndsIt(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test));
        var actor = villager(test, 1);
        StoryGameTest.chosen(test, owner).thenExecute(() -> {
            var first = ask(owner, actor);
            var again = ask(owner, actor);
            test.assertTrue(again.equals(first), "重说时换了邀请");
            test.assertTrue(owner.offers().size() == 2, "重说没有补发同一行");
            owner.choose(again, again.buttons().size() - 1);
            lastReply(test, owner, "chat.meridian_story.later");
            test.assertTrue(owner.heard("screen.meridian_story.choice_echo"), "改日选项没有回显动作");
            test.assertTrue(owner.state().getEnding().isEmpty(), "改日再谈消耗了章节");
            owner.choose(first);
            lastReply(test, owner, "screen.meridian_story.choice_repeated");
            owner.choose(ask(owner, actor));
            test.assertTrue(owner.state().getEnding().equals("declined"), "告辞后无法再谈");
            owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void clickingFromAfarKeepsTheRound(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test));
        var actor = villager(test, 1);
        StoryGameTest.chosen(test, owner).thenExecute(() -> {
            var offer = ask(owner, actor);
            owner.player().setPos(actor.position().add(0, FAR, 0));
            owner.choose(offer);
            lastReply(test, owner, "screen.meridian_story.choice_too_far");
            test.assertTrue(owner.state().getEnding().isEmpty(), "隔着老远点成了");
            owner.player().setPos(actor.position());
            owner.choose(offer);
            test.assertTrue(owner.state().getEnding().equals("declined"), "走近以后再点没有成立");
            owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void eachSpeakerKeepsTheirOwnRound(GameTestHelper test) {
        // 甲、乙先后开口，回头点甲的照样成立；同一步办完以后，乙的那一轮说清是有了变化。
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test));
        var first = villager(test, 1);
        var second = villager(test, 2);
        StoryGameTest.chosen(test, owner).thenExecute(() -> {
            var fromFirst = ask(owner, first);
            var fromSecond = ask(owner, second);
            owner.choose(fromFirst);
            lastReply(test, owner, "chat.meridian_story.agreed");
            test.assertTrue(owner.state().getEnding().equals("declined"), "后开口的人顶掉了先开口的");
            owner.choose(fromSecond);
            lastReply(test, owner, "screen.meridian_story.choice_changed");
            owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void speakerGoneIsSaidPlainly(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test));
        var actor = villager(test, 1);
        StoryGameTest.chosen(test, owner).thenExecute(() -> {
            var offer = ask(owner, actor);
            actor.discard();
            owner.choose(offer);
            lastReply(test, owner, "screen.meridian_story.choice_gone");
            test.assertTrue(owner.state().getEnding().isEmpty(), "人不在了还点成了");
            owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void forgedTicketsAndRevisionsAreRefused(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test));
        var actor = villager(test, 1);
        StoryGameTest.chosen(test, owner).thenExecute(() -> {
            var offer = ask(owner, actor);
            var genuine = (CompoundTag) offer.click(0).payload().orElseThrow();
            var stranger = genuine.copy();
            stranger.putString("session", UUID.randomUUID().toString());
            click(owner, stranger);
            lastReply(test, owner, EXPIRED);
            var stale = genuine.copy();
            stale.putLong("revision", genuine.getLongOr("revision", 0) - 1);
            click(owner, stale);
            lastReply(test, owner, "screen.meridian_story.choice_unavailable");
            var outside = genuine.copy();
            outside.putInt("option", offer.buttons().size());
            click(owner, outside);
            lastReply(test, owner, "screen.meridian_story.choice_unavailable");
            test.assertTrue(owner.state().getEnding().isEmpty(), "伪造的点击被认下了");
            owner.choose(offer);
            test.assertTrue(owner.state().getEnding().equals("declined"), "伪造的点击耗掉了真邀请");
            owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void newerRoundFromTheSameSpeakerPointsToTheLatestRow(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test));
        var player = owner.player();
        var pending = new PendingChoices<String>();
        var name = Component.literal("甲");
        var old = new StoryChat.Selection(pending.put(player, "one", name, "旧"), 1, 0);
        var other = new StoryChat.Selection(pending.put(player, "two", name, "旧"), 1, 0);
        var fresh = new StoryChat.Selection(pending.put(player, "one", name, "新"), 1, 0);
        test.assertTrue(pending.find(player, old).isEmpty() && pending.find(player, fresh).isPresent(),
                "同一个人的新一轮没有顶掉旧的");
        test.assertTrue(pending.find(player, other).isPresent(), "一个人的新一轮顶掉了别人的");
        var tag = new CompoundTag();
        tag.putString("session", old.nonce());
        tag.putLong("revision", 1);
        tag.putInt("option", 0);
        click(owner, tag);
        lastReply(test, owner, "screen.meridian_story.choice_replaced");
        pending.leave(player);
        test.assertTrue(pending.find(player, fresh).isEmpty(), "下线后还留着选项");
        owner.close();
        test.succeed();
    }

    private static Villager villager(GameTestHelper test, int x) {
        var actor = test.spawn(EntityTypes.VILLAGER, x, 1, 1);
        actor.setNoAi(true /* noAi */);
        actor.setInvulnerable(true);
        return actor;
    }

    private static Invitation ask(StoryPlayer owner, Villager actor) {
        owner.player().setPos(actor.position());
        StoryGameTest.use(owner, actor);
        return owner.offers().getLast();
    }

    private static void click(StoryPlayer owner, CompoundTag payload) {
        new ServerboundCustomClickActionPacket(StoryChat.ACTION, Optional.of(payload))
                .handle(owner.player().connection);
    }

    private static void lastReply(GameTestHelper test, StoryPlayer player, String key) {
        var last = player.chat().getLast();
        var expected = Component.translatable(key).withStyle(ChatFormatting.GRAY);
        boolean sameKey = last.getContents() instanceof TranslatableContents text && text.getKey().equals(key);
        test.assertTrue(sameKey && last.getStyle().equals(expected.getStyle()), "末行未收到灰字 " + key + "，实际 "
                + player.chat().getLast().getString());
    }
}
