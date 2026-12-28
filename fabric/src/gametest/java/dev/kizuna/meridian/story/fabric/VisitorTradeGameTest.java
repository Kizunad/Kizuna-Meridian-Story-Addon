package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.HumanControl;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.phys.Vec3;

/** 借村民身子的剧情人物不开原版买卖；别的仓排在后面的搭话、命名牌不受影响，寻常村民照旧做买卖。 */
public final class VisitorTradeGameTest {
    private static final int LIMIT = 400;
    /** 和江湖往来（Social）的搭话同一个阶段名、同一种排法：只声明在默认阶段之后。 */
    private static final Identifier TALK = Identifier.parse("meridian_social:talk");

    @GameTest(maxTicks = LIMIT)
    public void laterTalkStillReachesTownsfolkAndNoTradeOpens(GameTestHelper test) {
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var player = person.player();
        var townsman = trader(test, 2);
        townsman.addTag(StoryPoses.PLAYER_SKELETON);
        var talks = new AtomicInteger();
        UseEntityCallback.EVENT.addPhaseOrdering(Event.DEFAULT_PHASE, TALK);
        UseEntityCallback.EVENT.register(TALK, (user, level, hand, entity, hit) -> {
            if (entity != townsman || talks.get() > 0) {
                return InteractionResult.PASS;
            }
            talks.incrementAndGet();
            return InteractionResult.SUCCESS;
        });
        ready(test, person).thenExecute(() -> {
            rightClick(player, townsman);
            test.assertTrue(talks.get() == 1, "镇民的右键没轮到搭话");
            test.assertTrue(!(player.containerMenu instanceof MerchantMenu), "搭上话还开了原版买卖");
            // 这一回没人接：落到村民自己手里也不开买卖。
            rightClick(player, townsman);
            test.assertTrue(!(player.containerMenu instanceof MerchantMenu), "没人接的右键开出了原版买卖");
            // 同一个人脱了剧情的标签就照旧做买卖：上面两句才算真拦住了，不是本来就开不出来。
            townsman.removeTag(StoryPoses.PLAYER_SKELETON);
            trades(test, player, townsman);
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void nameTagStillWorksOnTheCast(GameTestHelper test) {
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var player = person.player();
        var visitor = trader(test, 2);
        visitor.addTag("meridian_humanoid.visitor");
        var tag = new ItemStack(Items.NAME_TAG);
        var name = Component.literal("阿四");
        tag.set(DataComponents.CUSTOM_NAME, name);
        player.setItemInHand(InteractionHand.MAIN_HAND, tag);
        ready(test, person).thenExecute(() -> {
            rightClick(player, visitor);
            test.assertTrue(name.equals(visitor.getCustomName()), "命名牌让剧情人物吃掉了");
            test.assertTrue(!(player.containerMenu instanceof MerchantMenu), "来客开出了原版买卖");
            person.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = LIMIT)
    public void plainVillagersStillTrade(GameTestHelper test) {
        var person = StoryPlayer.join(test, UUID.randomUUID());
        var villager = trader(test, 2);
        ready(test, person).thenExecute(() -> {
            trades(test, person.player(), villager);
            person.close();
        }).thenSucceed();
    }

    /** 刚进服的人身体还没就绪，右键不作数。 */
    private static GameTestSequence ready(GameTestHelper test, StoryPlayer person) {
        return test.startSequence().thenWaitUntil(() ->
                test.assertTrue(new StoryBodies().read(person.player()).isPresent(), "等待身体"));
    }

    private static void trades(GameTestHelper test, ServerPlayer player, Villager villager) {
        rightClick(player, villager);
        test.assertTrue(player.containerMenu instanceof MerchantMenu, "寻常村民的买卖也没了：开着 "
                + player.containerMenu.getClass().getSimpleName() + "，货 " + villager.getOffers().size() + " 样，孩子 "
                + villager.isBaby() + "，活着 " + villager.isAlive() + "，在和 " + villager.getTradingPlayer()
                + " 做买卖，标签 " + villager.entityTags() + "，受控 " + HumanControl.controlled(player.getUUID()));
        player.closeContainer();
    }

    private static Villager trader(GameTestHelper test, int x) {
        var villager = test.spawn(EntityTypes.VILLAGER, new BlockPos(x, 2, 2));
        villager.setNoAi(true /* noAi */);
        var offers = new MerchantOffers();
        offers.add(new MerchantOffer(new ItemCost(Items.EMERALD), new ItemStack(Items.BREAD), 9 /* maxUses */, 1 /* xp */, 0));
        villager.setOffers(offers);
        return villager;
    }

    /** 和服务端收到右键包时同一个次序：先问各仓的监听，没人接才轮到实体自己。 */
    static void rightClick(ServerPlayer player, net.minecraft.world.entity.Entity entity) {
        if (UseEntityCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, entity, null)
                == InteractionResult.PASS) {
            player.interactOn(entity, InteractionHand.MAIN_HAND, Vec3.ZERO);
        }
    }
}
