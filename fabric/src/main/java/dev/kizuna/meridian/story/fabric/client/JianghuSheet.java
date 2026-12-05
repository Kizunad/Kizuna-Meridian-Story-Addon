package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.inventoryui.client.ClientModule;
import dev.kizuna.inventoryui.theme.ThemeTokens;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.story.fabric.client.JianghuSections.Row;
import dev.kizuna.meridian.story.server.StoryProgress;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.ui.client.BodyUiModule;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;

/**
 * 「江湖」窗里品德那一节：品德带正中刻度和段名，取向与资质，再列最近三笔缘由。
 * 数据就是服务端发给本人的身体快照里那份剧情进度，旧档未迁入正式账的照迁移后的样子显示。
 * 快照不管有没有读过修炼卷都会发给本人，所以这一节不受内观锁。
 */
public final class JianghuSheet implements JianghuSections.Section {
    private static final String PREFIX = "story.meridian_story.wuxia.";
    private static final int GAUGE_CELLS = 11;
    private static final char TRACK = '─';
    private static final char CENTER = '┼';
    private static final char MARK = '●';
    private final List<Runnable> listeners = new ArrayList<>();
    private BodyUiModule source;
    private WuxiaJourney last = WuxiaJourney.getDefaultInstance();

    @Override
    public List<Row> rows() {
        return rows(journey());
    }

    /** 一份江湖账摆成几行；还没定取向、账上也没有一笔时只有一行说明。 */
    static List<Row> rows(WuxiaJourney journey) {
        var rows = new ArrayList<Row>();
        if (unset(journey)) {
            rows.add(new Row(text("sheet.unset"), ThemeTokens.MUTED_TEXT));
            return rows;
        }
        int morality = journey.getMorality();
        // 每行都短到不折行：品德和段名一行，刻度尺单独一行。
        rows.add(new Row(morality(journey), ThemeTokens.TEXT));
        rows.add(new Row(gauge(morality), ThemeTokens.TEXT));
        if (!journey.getPath().isEmpty()) {
            rows.add(new Row(text("sheet.aptitude", text("path." + journey.getPath()), journey.getAptitude()),
                    ThemeTokens.TEXT));
        }
        if (journey.getRecentCount() > 0) {
            rows.add(new Row(text("sheet.recent"), ThemeTokens.MUTED_TEXT));
            for (var deed : journey.getRecentList()) {
                rows.add(new Row(text("deed." + deed.getReason(), WuxiaRules.signed(deed.getDelta())),
                        ThemeTokens.MUTED_TEXT));
            }
        }
        return rows;
    }

    @Override
    public Optional<Component> summary() {
        var journey = journey();
        if (unset(journey)) {
            return Optional.of(text("sheet.unset.short"));
        }
        return Optional.of(morality(journey));
    }

    @Override
    public Runnable listen(Runnable changed) {
        listeners.add(changed);
        return () -> listeners.remove(changed);
    }

    /** 每个客户端刻看一眼：江湖账和上次摆的不一样了才通知，身体别的读数变了不重摆。 */
    void poll() {
        var journey = journey();
        if (journey.equals(last)) {
            return;
        }
        last = journey;
        List.copyOf(listeners).forEach(Runnable::run);
    }

    private WuxiaJourney journey() {
        // 身体快照由界面附属收着；还没到（刚进世界的头几刻）时按空账显示。
        if (source == null) {
            source = FabricLoader.getInstance().getEntrypoints("kizuna_inventory_ui", ClientModule.class).stream()
                    .filter(BodyUiModule.class::isInstance).map(BodyUiModule.class::cast).findFirst().orElseThrow();
        }
        BodySnapshot body = source.snapshot();
        if (body == null) {
            return WuxiaJourney.getDefaultInstance();
        }
        return WuxiaRules.migrate(StoryProgress.read(body).getWuxia());
    }

    private static boolean unset(WuxiaJourney journey) {
        return journey.getPath().isEmpty() && journey.getLedgerCount() == 0;
    }

    private static Component morality(WuxiaJourney journey) {
        int morality = journey.getMorality();
        return text("sheet.morality", WuxiaRules.signed(morality), text("band." + Band.of(morality).key));
    }

    /** 邪正两端一条短刻度，正中一道竖线，圆点落在当前品德的位置。 */
    static Component gauge(int morality) {
        int span = WuxiaRules.MORALITY_MAX - WuxiaRules.MORALITY_MIN;
        int mark = Math.round((float) (morality - WuxiaRules.MORALITY_MIN) * (GAUGE_CELLS - 1) / span);
        var bar = new StringBuilder();
        for (int cell = 0; cell < GAUGE_CELLS; cell++) {
            if (cell == mark) {
                bar.append(MARK);
            } else if (cell == GAUGE_CELLS / 2) {
                bar.append(CENTER);
            } else {
                bar.append(TRACK);
            }
        }
        return Component.empty().append(text("sheet.gauge.evil")).append(" " + bar + " ")
                .append(text("sheet.gauge.good"));
    }

    private static Component text(String key, Object... args) {
        return Component.translatable(PREFIX + key, args);
    }
}
