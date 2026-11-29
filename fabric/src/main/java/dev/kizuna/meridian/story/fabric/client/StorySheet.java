package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.story.server.StoryProgress;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.ui.api.SurfaceNotes;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;

/**
 * 新版体表窗下方的江湖几行：品德带正中刻度和段名，取向与资质，再列最近三笔缘由。
 * 数据就是服务端发给本人的身体快照里那份剧情进度，旧档未迁入正式账的照迁移后的样子显示。
 */
public final class StorySheet implements SurfaceNotes {
    private static final String PREFIX = "story.meridian_story.wuxia.";
    private static final int GAUGE_CELLS = 11;
    private static final char TRACK = '─';
    private static final char CENTER = '┼';
    private static final char MARK = '●';

    @Override
    public List<Component> notes(BodySnapshot body) {
        var journey = WuxiaRules.migrate(StoryProgress.read(body).getWuxia());
        var lines = new ArrayList<Component>();
        if (journey.getPath().isEmpty() && journey.getLedgerCount() == 0) {
            lines.add(text("sheet.unset"));
            return lines;
        }
        int morality = journey.getMorality();
        // 每行都短到不折行：品德和段名一行，刻度尺单独一行。
        lines.add(text("sheet.morality", WuxiaRules.signed(morality), text("band." + Band.of(morality).key)));
        lines.add(gauge(morality));
        if (!journey.getPath().isEmpty()) {
            lines.add(text("sheet.aptitude", text("path." + journey.getPath()), journey.getAptitude()));
        }
        if (journey.getRecentCount() > 0) {
            lines.add(text("sheet.recent"));
            for (var deed : journey.getRecentList()) {
                lines.add(text("deed." + deed.getReason(), WuxiaRules.signed(deed.getDelta())));
            }
        }
        return lines;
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
