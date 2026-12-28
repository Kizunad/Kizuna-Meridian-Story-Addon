package dev.kizuna.meridian.origin.fabric.client;

import dev.kizuna.inventoryui.client.InventoryUiClient;
import dev.kizuna.inventoryui.workspace.UiVersion;
import dev.kizuna.meridian.story.fabric.PhysiqueScene;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** 通过正式出身界面的挑选和确认回调操作，截图前核实屏幕上的卡片。 */
public final class StoryOriginCards {
    private StoryOriginCards() {
        // 复用当前屏幕里的候选与按钮。
    }

    /**
     * 这几个场景操作和截的都是旧版出身界面，而玩家缺省用新版（签筒）：切到旧版。候选要是已经按新版弹出来，
     * 合上它，让服务端把同一批再发一遍，这回开的是旧版。交回切之前用的那一版，后面还要看别的界面的场景拿它切回去。
     */
    public static UiVersion useClassic(Minecraft client) {
        var runtime = InventoryUiClient.runtime();
        UiVersion before = runtime.uiVersion();
        runtime.uiVersion(UiVersion.CLASSIC);
        if (client.gui.screen() instanceof OriginLotsScreen) {
            client.gui.setScreen(null);
            client.player.connection.sendCommand("meridian body origin");
        }
        return before;
    }

    public static boolean ordinaryAndLoneStar(OriginScreen screen) {
        // 候选必须恰好是这两张，且当前视口真的并排排版。
        var offer = screen.offer();
        var ids = offer.getCardsList().stream().map(card -> card.getId()).collect(Collectors.toSet());
        return !offer.getChosen() && screen.sideBySide()
                && ids.equals(Set.of(PhysiqueScene.ORDINARY, PhysiqueScene.LONE));
    }

    public static boolean chosen(OriginScreen screen, String id) {
        // 复看时宿主只发送已选出身。
        var offer = screen.offer();
        return offer.getChosen() && offer.getCardsCount() == 1 && offer.getCards(0).getId().equals(id);
    }

    public static void chooseOrdinary(OriginScreen screen) {
        choose(screen, PhysiqueScene.ORDINARY);
    }

    public static void choose(OriginScreen screen, String id) {
        // 与玩家点「就是它」再点确认经过同一条发送路径。
        var card = screen.offer().getCardsList().stream().filter(value -> value.getId().equals(id))
                .findFirst().orElseThrow();
        screen.pick(card);
        screen.settle();
    }

    public static boolean lotsOpen(Screen screen) {
        return screen instanceof OriginLotsScreen;
    }

    public static boolean lotsDealt(Screen screen, Set<String> ids) {
        // 新版签筒：候选恰好是这几支，还没选，签都发完立稳了。
        if (!(screen instanceof OriginLotsScreen lots)) {
            return false;
        }
        var offer = lots.offer();
        var shown = offer.getCardsList().stream().map(card -> card.getId()).collect(Collectors.toSet());
        return !offer.getChosen() && shown.equals(ids) && lots.stage().phase() == OriginStage.Phase.IDLE;
    }

    public static void lookAtLot(Screen screen, String id) {
        // 与玩家点那支签经过同一个入口。
        var lots = (OriginLotsScreen) screen;
        var cards = lots.offer().getCardsList();
        for (int index = 0; index < cards.size(); index++) {
            if (cards.get(index).getId().equals(id)) {
                if (!lots.focus(index)) {
                    throw new IllegalStateException("签没提起来：" + id);
                }
                return;
            }
        }
        throw new IllegalStateException("签筒里没有这一支：" + id);
    }

    public static boolean lotPaperOpen(Screen screen) {
        // 签文纸完全摊开，可以点「就是它」了。
        return screen instanceof OriginLotsScreen lots && lots.paperOpen()
                && lots.stage().phase() == OriginStage.Phase.CONFIRMING;
    }

    public static void settleLot(Screen screen) {
        // 点「就是它」，问一遍，再确认；之后签筒盖印、自己合上。
        var lots = (OriginLotsScreen) screen;
        lots.ask();
        if (!lots.asked()) {
            throw new IllegalStateException("点了「就是它」没有先问一遍");
        }
        lots.settle();
        if (lots.stage().phase() != OriginStage.Phase.SEALING) {
            throw new IllegalStateException("定下以后没有开始盖印");
        }
    }

    /** 签都立稳、还没选。 */
    public static boolean lotsIdle(Screen screen) {
        return screen instanceof OriginLotsScreen lots && !lots.offer().getChosen()
                && lots.stage().phase() == OriginStage.Phase.IDLE;
    }

    public static java.util.List<String> lotIds(Screen screen) {
        return ((OriginLotsScreen) screen).offer().getCardsList().stream().map(card -> card.getId()).toList();
    }
}
