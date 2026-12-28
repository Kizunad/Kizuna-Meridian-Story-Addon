package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.server.RiverPageRules;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** {@link dev.kizuna.meridian.story.api.RiverPages} 的实现：学没学会看功法库，给没给过记在剧情进度里。 */
public final class RiverPageDesk {
    private static final String SCROLL = "_scroll";
    private static StoryStore store;

    private RiverPageDesk() { }

    static void register(StoryStore progress) {
        store = progress;
    }

    public static boolean missing(ServerPlayer player) {
        return next(player).isPresent();
    }

    public static Optional<ItemStack> take(ServerPlayer player) {
        var page = next(player);
        if (page.isEmpty()) {
            return Optional.empty();
        }
        // 先记账再给：记不进去就不给，免得同一页出两张。
        boolean booked = store.change(player, view -> view.progress().toBuilder()
                .setRiver(RiverPageRules.given(view.progress().getRiver(), page.get(), view.facts().ticks()))
                .build());
        return booked ? Optional.of(new ItemStack(item(page.get()))) : Optional.empty();
    }

    private static Optional<String> next(ServerPlayer player) {
        if (store == null || !TechniqueFabric.running()) {
            return Optional.empty();
        }
        return store.read(player).flatMap(view ->
                RiverPageRules.next(view.progress().getRiver(), held(player), view.facts().ticks()));
    }

    private static Set<String> held(ServerPlayer player) {
        var service = TechniqueFabric.service();
        Set<TechniqueReference> known = service.known(player.getUUID()).stream()
                .map(entry -> entry.technique()).collect(Collectors.toSet());
        var held = new HashSet<String>();
        for (String page : RiverPageRules.PAGES) {
            var volume = service.registry().findVolume(page).orElseThrow();
            Item scroll = item(page);
            if (known.containsAll(volume.getTechniquesList())
                    || player.getInventory().contains(stack -> stack.is(scroll))) {
                held.add(page);
            }
        }
        return held;
    }

    static Item item(String page) {
        return TechniqueScrollItems.scrolls().get(Identifier.parse(page + SCROLL));
    }
}
