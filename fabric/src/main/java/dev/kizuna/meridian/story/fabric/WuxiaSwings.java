package dev.kizuna.meridian.story.fabric;

import net.minecraft.server.level.ServerPlayer;

/** 服务端收到本人的挥手包：转给正在比试的据点（姜照砚等你收势再抢一步）。 */
public final class WuxiaSwings {
    private WuxiaSwings() { }

    public static void swung(ServerPlayer player) {
        if (StoryChat.wuxia != null) {
            StoryChat.wuxia.terrace.swung(player);
        }
    }
}
