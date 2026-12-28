package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** 抄本外传时主人不在线：先记下是谁，等他上线再排执事来问。 */
final class SectLeaks extends SavedData {
    private static final Codec<SectLeaks> CODEC = UUIDUtil.STRING_CODEC.listOf()
            .xmap(SectLeaks::new, leaks -> List.copyOf(leaks.owners));
    private static final SavedDataType<SectLeaks> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_story:sect_leaks"), SectLeaks::new, CODEC, null);
    private final Set<UUID> owners = new HashSet<>();

    SectLeaks() { }

    private SectLeaks(List<UUID> owners) {
        this.owners.addAll(owners);
    }

    static SectLeaks get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    void add(UUID owner) {
        if (owners.add(owner)) {
            setDirty();
        }
    }

    boolean holds(UUID owner) {
        return owners.contains(owner);
    }

    void clear(UUID owner) {
        if (owners.remove(owner)) {
            setDirty();
        }
    }
}
