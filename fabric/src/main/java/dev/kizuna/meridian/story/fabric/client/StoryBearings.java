package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.inventoryui.theme.ThemeTokens;
import dev.kizuna.meridian.story.fabric.JianghuBearings;
import dev.kizuna.meridian.story.fabric.JianghuBearings.Bearings;
import dev.kizuna.meridian.story.fabric.client.JianghuSections.Row;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 客户端手里最近一份方向步数（{@link JianghuBearings}），「江湖」窗读它；遗落之物自成一节，摆在最上面。
 * 服务端刚在聊天里列出去向时替玩家打开聊天框：别的界面还开着就等它合上再开。答完以后停一会儿让人看清回话，
 * 再把这个聊天框合上；玩家自己打开的、正打着字的不动。
 */
final class StoryBearings {
    /** 排在出身目标那一节上面：刚死过一回，先看东西掉在哪。 */
    private static final int LEFT_ORDER = 10;
    private static final String LEFT = "story.meridian_story.bearings.left";
    private static final List<Runnable> LISTENERS = new ArrayList<>();
    private static Bearings current = Bearings.NONE;
    /** 答完以后聊天框再留这么久。 */
    private static final int READ_TICKS = 40;
    private static boolean choices;
    /** 替他打开的那个聊天框；没有是 null。 */
    private static Screen opened;
    /** 再过几刻合上它；负数是还没答完。 */
    private static int closing = -1;

    private StoryBearings() { }

    static void initialize() {
        ClientPlayNetworking.registerGlobalReceiver(JianghuBearings.BEARINGS, (bearings, context) -> receive(bearings));
        ClientPlayNetworking.registerGlobalReceiver(JianghuBearings.OPEN_CHOICES, (open, context) -> {
            choices = true;
            closing = -1;
        });
        ClientPlayNetworking.registerGlobalReceiver(JianghuBearings.CLOSE_CHOICES, (close, context) -> {
            choices = false;
            closing = READ_TICKS;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            choices = false;
            opened = null;
            closing = -1;
            receive(Bearings.NONE);
        }));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (choices && client.player != null && client.gui.screen() == null && client.gui.overlay() == null) {
                choices = false;
                client.gui.openChatScreen(ChatComponent.ChatMethod.MESSAGE);
                opened = client.gui.screen();
            }
            closeAnswered(client);
        });
        JianghuSections.register(LEFT_ORDER, new LeftSection());
    }

    private static void closeAnswered(Minecraft client) {
        if (opened != null && client.gui.screen() != opened) {
            opened = null;
        }
        if (closing < 0 || closing-- > 0 || opened == null) {
            return;
        }
        boolean typing = opened.children().stream()
                .anyMatch(child -> child instanceof EditBox box && !box.getValue().isEmpty());
        if (!typing) {
            client.gui.setScreen(null);
        }
        opened = null;
    }

    static Bearings current() {
        return current;
    }

    static Runnable listen(Runnable listener) {
        LISTENERS.add(listener);
        return () -> LISTENERS.remove(listener);
    }

    /** 点了「去向未定」：合上背包，请服务端重新列一遍，列好以后聊天框自己打开。 */
    static void choosePath() {
        var client = Minecraft.getInstance();
        if (client.player != null) {
            client.player.closeContainer();
        }
        ClientPlayNetworking.send(new JianghuBearings.AskPath());
    }

    static void receive(Bearings bearings) {
        current = bearings;
        List.copyOf(LISTENERS).forEach(Runnable::run);
    }

    /** 死后掉在原地的东西，一处一行；走到就没了。 */
    static final class LeftSection implements JianghuSections.Section {
        @Override
        public List<Row> rows() {
            return rows(current);
        }

        static List<Row> rows(Bearings bearings) {
            return bearings.left().stream().map(way -> new Row(line(way), ThemeTokens.TEXT)).toList();
        }

        private static Component line(String way) {
            return way.isEmpty() ? Component.translatable(LEFT + ".elsewhere") : Component.translatable(LEFT, way);
        }

        @Override
        public Optional<Component> summary() {
            // 收小以后那一行写最近掉的那一处。
            return current.left().isEmpty() ? Optional.empty() : Optional.of(line(current.left().getLast()));
        }

        @Override
        public Runnable listen(Runnable changed) {
            return StoryBearings.listen(changed);
        }
    }
}
