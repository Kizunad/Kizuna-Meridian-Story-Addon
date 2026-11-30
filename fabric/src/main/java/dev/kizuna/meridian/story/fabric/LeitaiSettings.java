package dev.kizuna.meridian.story.fabric;

import com.google.gson.JsonParser;
import dev.kizuna.meridian.story.server.LeitaiRules;
import dev.kizuna.meridian.story.server.LeitaiRules.Chance;
import java.io.IOException;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;

/** 论剑观武台的随包配置：数据包里的一个文件，整合包可以用同名文件盖掉。 */
final class LeitaiSettings {
    static final Identifier FILE = Identifier.parse("meridian_story:meridian_story/site/leitai.json");

    private LeitaiSettings() { }

    /** 村子旁边有台的几率；文件缺了用随包默认，写坏了报错并保留重载前的定义。 */
    static Chance load(MinecraftServer server) {
        var file = server.getResourceManager().getResource(FILE);
        if (file.isEmpty()) {
            return LeitaiRules.DEFAULT;
        }
        try (var reader = file.get().openAsReader()) {
            var chance = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("village_chance");
            return new Chance(chance.get("numerator").getAsInt(), chance.get("denominator").getAsInt());
        } catch (IOException | RuntimeException invalid) {
            throw new IllegalArgumentException("论剑观武台配置 " + FILE, invalid);
        }
    }
}
