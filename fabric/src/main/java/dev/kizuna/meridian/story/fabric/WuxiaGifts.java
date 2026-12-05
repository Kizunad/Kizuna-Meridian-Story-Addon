package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Master;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 江湖榜胜后赠卷：每位高手一个卷池（{@code meridian_story:scrolls/<人物键>}），池里只放他自己那一卷。
 * 胜的那一场当场给；老档里早已坐过这一席的，找他说话多一个「讨教」补给一次。给没给过记在
 * {@link WuxiaJourney#getGiftsList()}，先落档再交卷。
 */
final class WuxiaGifts {
    /** 已坐上这一席、赠卷还没拿过的人找他说话时多出来的选项键。 */
    static final String ASK = "ask_scroll";

    private WuxiaGifts() { }

    static Optional<Item> scroll(ServerPlayer player, Master master) {
        return StoryScrolls.pick(StoryScrolls.pool(master.key),
                StoryScrolls.seed(player.getStringUUID(), master.key));
    }

    /** 胜过他、没拿过、他那一卷已经出了。 */
    static boolean owed(ServerPlayer player, WuxiaJourney journey, Master master) {
        return WuxiaRules.giftOwed(journey, master) && scroll(player, master).isPresent();
    }

    /** 先记下已给，再由他递过来、说一句；不该给或池还空着返回 false。 */
    static boolean bestow(WuxiaRecord records, ServerPlayer player, Mob giver, Master master) {
        var scroll = scroll(player, master);
        if (scroll.isEmpty() || !records.change(player, (journey, day) -> WuxiaRules.gift(journey, master))) {
            return false;
        }
        StoryScrolls.hand(giver, player, new ItemStack(scroll.get()), master.key + "_scroll");
        player.sendSystemMessage(WuxiaRoad.text("gift." + master.key)
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        HumanoidSpeech.SPOKE.invoker().spoke(giver, player, WuxiaRoad.text("gift." + master.key + ".say"));
        return true;
    }
}
