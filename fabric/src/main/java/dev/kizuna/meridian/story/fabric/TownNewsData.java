package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.story.api.TownNews;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** {@link TownNews} 的存档（主世界 {@code data/meridian_story/town_news.dat}）和榜文上那一页。 */
public final class TownNewsData extends SavedData {
    private static final Codec<TownNews.Town> TOWN = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf("key").forGetter(TownNews.Town::key),
            Codec.STRING.fieldOf("name").forGetter(TownNews.Town::name),
            BlockPos.CODEC.fieldOf("at").forGetter(TownNews.Town::at)
    ).apply(instance, TownNews.Town::new));
    private static final Codec<TownNewsData> CODEC = TOWN.listOf().xmap(TownNewsData::new, data -> data.towns);
    private static final SavedDataType<TownNewsData> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:town_news"), () -> new TownNewsData(List.of()), CODEC, null);
    static final String KEY = "story.meridian_story.board.town.";
    private static final String[] DIRECTIONS = {"south", "southwest", "west", "northwest", "north", "northeast", "east", "southeast"};

    private final List<TownNews.Town> towns;

    private TownNewsData(List<TownNews.Town> saved) {
        towns = new ArrayList<>(saved);
    }

    public static TownNewsData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public List<TownNews.Town> towns() {
        return List.copyOf(towns);
    }

    public boolean put(TownNews.Town town) {
        if (towns.contains(town)) {
            return false;
        }
        towns.removeIf(old -> old.key().equals(town.key()));
        towns.add(town);
        setDirty();
        return true;
    }

    /** 撤掉一座（测试收尾用）。 */
    boolean remove(String key) {
        boolean removed = towns.removeIf(town -> town.key().equals(key));
        if (removed) {
            setDirty();
        }
        return removed;
    }

    /** 榜文第二页：离这块牌子最近的那座镇在哪个方向。没有镇讯为空。 */
    static java.util.Optional<Component> page(ServerLevel level, BlockPos board) {
        return get(level).towns.stream()
                .min(java.util.Comparator.comparingDouble(town -> town.at().distSqr(board)))
                .map(town -> Component.translatable(KEY + "heard",
                        Component.translatable(KEY + "dir." + direction(board, town.at())),
                        Component.translatableWithFallback(KEY + "name." + town.name(), town.name())));
    }

    /** 八方位：北是 -Z，东是 +X。 */
    static String direction(BlockPos from, BlockPos to) {
        double yaw = Math.toDegrees(Math.atan2(-(to.getX() - from.getX()), to.getZ() - from.getZ()));
        return DIRECTIONS[Math.floorMod((int) Math.round(yaw / 45.0), DIRECTIONS.length)];
    }
}
