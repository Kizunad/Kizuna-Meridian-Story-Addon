package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.human.fabric.HumanProjectileItems;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.world.TechniqueWorldItems;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.HeldItemRules;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.HeldItems;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.ProjectileWeaponCategory;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueBook;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueDefinition;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.server.TechniqueHeldItems;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.GameType;

/** 鬼市独有的兵器、杂物和书：数值照铁档、功法按标签认得出、不能合成、只挂在鬼市标签上。 */
public final class GhostRelicsGameTest {
    private static final String DOOR_BREAKER_CLEAVE = "meridian_door_breaker:cleave";
    private static final String WAYFARER_FULL_DRAW = "meridian_wayfarer:full_draw";
    private static final double HAMMER_TOTAL_DAMAGE = 9.0;
    private static final double HAMMER_ATTACKS_PER_SECOND = 0.8;
    private static final double EPSILON = 1.0E-6;
    /** Humanoid 的公开排除标签（Persistence.md）：出生配装一律不发里面的物品。 */
    private static final String NEVER_ISSUED_AT_BIRTH = "meridian_humanoid:never_issued_at_birth";
    /** 功法和出生配装按这些标签认兵器；Story 自家物品挂进任何一个，都要进排除标签。 */
    private static final List<String> WEAPON_TAGS = List.of(
            "minecraft:swords", "minecraft:spears", "minecraft:axes", "minecraft:enchantable/weapon",
            "minecraft:enchantable/bow", "minecraft:enchantable/mace",
            "meridian_door_breaker:axes", "meridian_wayfarer:bows", "meridian_story:scabbard_blades");
    /** 名字、模型和说明是各自的，其余组件要和对照的原版铁档兵器一模一样。 */
    private static final Set<DataComponentType<?>> OWN = Set.of(
            DataComponents.ITEM_NAME, DataComponents.ITEM_MODEL, DataComponents.LORE);

    @GameTest
    public void weaponsCopyTheirVanillaIronCounterparts(GameTestHelper test) {
        // 刀照铁剑、矛照铁矛、斧照铁斧、弓照原版弓，组件逐项相同；锤没有原版铁档，单独核伤害和攻速。
        same(test, GhostRelics.SABER, Items.IRON_SWORD);
        same(test, GhostRelics.SPEAR, Items.IRON_SPEAR);
        same(test, GhostRelics.AXE, Items.IRON_AXE);
        same(test, GhostRelics.BOW, Items.BOW);
        var hammer = new ItemStack(GhostRelics.HAMMER);
        test.assertTrue(hammer.getMaxDamage() == Items.IRON_SWORD.getDefaultInstance().getMaxDamage(),
                "锤的耐久不是铁档 " + hammer.getMaxDamage());
        // 假人换手持物要到下一 tick 才刷新属性，这里直接用玩家基础值加锤的主手修正算满伤和攻速。
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        double damage = mainHand(player, hammer, Attributes.ATTACK_DAMAGE);
        double speed = mainHand(player, hammer, Attributes.ATTACK_SPEED);
        test.assertTrue(Math.abs(damage - HAMMER_TOTAL_DAMAGE) < EPSILON, "锤的伤害 " + damage);
        test.assertTrue(Math.abs(speed - HAMMER_ATTACKS_PER_SECOND) < EPSILON, "锤的攻速 " + speed);
        test.assertTrue(hammer.has(DataComponents.WEAPON), "锤没有兵器组件，打人不掉耐久");
        test.succeed();
    }

    @GameTest
    public void weaponTagsPointTechniquesAtTheRightClass(GameTestHelper test) {
        // 功法按物品标签认兵器：刀进剑类标签，斧进斧类，弓进行矢的弓类；锤和矛挂原版附魔与兵器类标签。
        tagged(test, GhostRelics.SABER, "minecraft:swords");
        tagged(test, GhostRelics.SPEAR, "minecraft:spears");
        tagged(test, GhostRelics.AXE, "minecraft:axes");
        tagged(test, GhostRelics.AXE, "meridian_door_breaker:axes");
        tagged(test, GhostRelics.BOW, "meridian_wayfarer:bows");
        tagged(test, GhostRelics.BOW, "minecraft:enchantable/bow");
        tagged(test, GhostRelics.HAMMER, "minecraft:enchantable/mace");
        tagged(test, GhostRelics.HAMMER, "minecraft:enchantable/weapon");
        tagged(test, GhostRelics.HAMMER, "minecraft:enchantable/durability");
        test.succeed();
    }

    @GameTest
    public void sabreCastsTheYunxiThrust(GameTestHelper test) {
        // 读过云溪上卷的凡人：手里是木棍时追风直刺不受理，换上缺口血刀就受理，证明剑法认这把刀。
        try (var actor = StoryPlayer.join(test, UUID.randomUUID())) {
            var player = actor.player();
            YunxiGameTest.prepare(test, player);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
            test.assertTrue(!cast(player, YunxiForms.THRUST).hasBinding(), "拿木棍也放出了追风直刺");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(GhostRelics.SABER));
            var outcome = cast(player, YunxiForms.THRUST);
            test.assertTrue(outcome.hasBinding(), "拿缺口血刀放不出追风直刺 " + outcome);
        }
        test.succeed();
    }

    @GameTest
    public void axeAndBowPassTheirTechniquesHeldItemRules(GameTestHelper test) {
        // 破门斩和行矢满月对境界和经脉另有要求，这里只核兵器这一侧：持物规则选中这件、归到对的兵器类。
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(GhostRelics.AXE));
        accepts(test, player, DOOR_BREAKER_CLEAVE, "axes", TechniqueWorldItems.inspect(player));
        // 远程式要宿主报双手的远程武器类别和弹药，人体包的采样就是正式起手用的那一份。
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(GhostRelics.BOW));
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.ARROW, 16));
        test.assertTrue(HumanProjectileItems.category(player.getMainHandItem()) == ProjectileWeaponCategory.BOW,
                "人体包不把断弦旧弓当弓");
        accepts(test, player, WAYFARER_FULL_DRAW, "bows", HumanProjectileItems.inspect(player));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
        boolean stickAccepted;
        try {
            stickAccepted = TechniqueHeldItems.find(rules(WAYFARER_FULL_DRAW), HumanProjectileItems.inspect(player),
                    definition(WAYFARER_FULL_DRAW)).isPresent();
        } catch (RuntimeException refused) {
            stickAccepted = false;
        }
        test.assertTrue(!stickAccepted, "拿木棍也能放满月，说明对照无效");
        test.succeed();
    }

    @GameTest
    public void relicsOnlyComeFromTheGhostMarket(GameTestHelper test) {
        // 没有任何配方产出这些东西；兵器和杂物挂旧物摊，书挂旧书摊。
        var relics = all();
        var crafted = test.getLevel().getServer().getRecipeManager().getRecipes().stream()
                .flatMap(holder -> holder.value().display().stream())
                .map(display -> display.result().resolveForFirstStack(
                        net.minecraft.world.item.crafting.display.SlotDisplayContext.fromLevel(test.getLevel())))
                .filter(stack -> relics.contains(stack.getItem()))
                .map(stack -> stack.getItem().toString())
                .collect(Collectors.toSet());
        test.assertTrue(crafted.isEmpty(), "鬼市独有的东西有配方 " + crafted);
        var wares = new java.util.ArrayList<Item>(GhostRelics.WEAPONS);
        wares.addAll(GhostRelics.CURIOS);
        wares.forEach(item -> tagged(test, item, "meridian_story:ghost_market/temple_wares"));
        GhostRelics.BOOKS.forEach(item -> tagged(test, item, "meridian_story:ghost_market/temple_books"));
        test.succeed();
    }

    @GameTest
    public void uniqueWeaponsAreNeverIssuedAtBirth(GameTestHelper test) {
        // 类人出生配兵器时先剔掉 Humanoid 的排除标签：五件鬼市兵器、养父的旧剑和它断了的半截点名在里面。
        var unique = new java.util.ArrayList<Item>(GhostRelics.WEAPONS);
        unique.add(GraveItems.SWORD);
        unique.add(GraveItems.BROKEN_SWORD);
        unique.forEach(item -> tagged(test, item, NEVER_ISSUED_AT_BIRTH));
        // 往后 Story 再往兵器类标签里挂自家东西，也得一起进排除标签，不然路人出生就可能拿到。
        var missing = BuiltInRegistries.ITEM.stream()
                .filter(item -> "meridian_story".equals(BuiltInRegistries.ITEM.getKey(item).getNamespace()))
                .filter(item -> WEAPON_TAGS.stream().anyMatch(tag -> inTag(item, tag)))
                .filter(item -> !inTag(item, NEVER_ISSUED_AT_BIRTH))
                // 兵器铺的两把刀、白蜡棍就是给学了刀法、棍法的生人配的寻常货；它们只经附魔标签进来，不在 minecraft:swords 里，见 TownSabersGameTest、TownStavesGameTest。
                .filter(item -> !TownSabers.ALL.contains(item) && !TownStaves.ALL.contains(item))
                .map(item -> BuiltInRegistries.ITEM.getKey(item).toString())
                .toList();
        test.assertTrue(missing.isEmpty(), "挂了兵器类标签却不在 #" + NEVER_ISSUED_AT_BIRTH + "：" + missing);
        test.succeed();
    }

    @GameTest
    public void booksOpenToTheirOwnPage(GameTestHelper test) {
        // 每本书一页，正文是这本书自己的翻译键。
        for (var book : GhostRelics.BOOKS) {
            var content = new ItemStack(book).get(DataComponents.WRITTEN_BOOK_CONTENT);
            test.assertTrue(content != null && content.pages().size() == 1, book + " 不是一页的书");
            String key = ((TranslatableContents) content.pages().getFirst().raw().getContents()).getKey();
            String id = BuiltInRegistries.ITEM.getKey(book).getPath();
            test.assertTrue(key.equals("book.meridian_story." + id + ".page"), book + " 的正文键 " + key);
            // 显示名走翻译键，不被书的标题盖掉（英文界面曾显示中文书名）。
            var name = new ItemStack(book).getHoverName();
            test.assertTrue(name.equals(Component.translatable("item.meridian_story." + id)), book + " 的显示名 " + name);
        }
        test.succeed();
    }

    private static List<Item> all() {
        var items = new java.util.ArrayList<Item>(GhostRelics.WEAPONS);
        items.addAll(GhostRelics.CURIOS);
        items.addAll(GhostRelics.BOOKS);
        return items;
    }

    private static void same(GameTestHelper test, Item relic, Item vanilla) {
        var ours = new ItemStack(relic).getComponents();
        var theirs = new ItemStack(vanilla).getComponents();
        for (var type : theirs.keySet()) {
            if (OWN.contains(type)) {
                continue;
            }
            test.assertTrue(java.util.Objects.equals(ours.get(type), theirs.get(type)),
                    relic + " 的 " + type + " 和 " + vanilla + " 不同：" + ours.get(type));
        }
    }

    private static void tagged(GameTestHelper test, Item item, String tag) {
        test.assertTrue(inTag(item, tag), item + " 不在 #" + tag);
    }

    private static boolean inTag(Item item, String tag) {
        return new ItemStack(item).is(TagKey.create(Registries.ITEM, Identifier.parse(tag)));
    }

    private static double mainHand(Player player, ItemStack stack,
                                   net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute) {
        double value = player.getAttributeBaseValue(attribute);
        var modifiers = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        for (var entry : modifiers.modifiers()) {
            if (entry.attribute().value() == attribute.value() && entry.slot().test(EquipmentSlot.MAINHAND)) {
                value += entry.modifier().amount();
            }
        }
        return value;
    }

    private static void accepts(GameTestHelper test, LivingEntity holder, String technique, String category,
                                HeldItems items) {
        var rules = rules(technique);
        var hand = TechniqueHeldItems.find(rules, items, definition(technique));
        test.assertTrue(hand.isPresent(), technique + " 的持物规则不收 " + holder.getMainHandItem());
        String chosen = TechniqueWorldItems.category(rules, holder.getMainHandItem()).getId();
        test.assertTrue(chosen.equals(category), technique + " 把 " + holder.getMainHandItem() + " 归到 " + chosen);
    }

    private static TechniqueDefinition definition(String id) {
        return TechniqueFabric.service().registry().findLatest(id).orElseThrow();
    }

    private static HeldItemRules rules(String id) {
        // 单式规则完整覆盖书级默认，和正式起手的解析一致。
        var definition = definition(id);
        if (definition.hasHeldItemRules()) {
            return definition.getHeldItemRules();
        }
        var reference = TechniqueReference.newBuilder().setId(definition.getId())
                .setVersion(definition.getVersion()).build();
        return TechniqueFabric.service().registry().bookOf(reference).map(TechniqueBook::getHeldItemRules)
                .orElse(HeldItemRules.getDefaultInstance());
    }

    private static dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastOutcome cast(Player player,
                                                                                               String form) {
        var reference = TechniqueReference.newBuilder().setId(form).setVersion(1).build();
        var request = CastRequest.newBuilder()
                .setBodyId(player.getStringUUID())
                .setTechnique(reference)
                .setCastId(UUID.randomUUID().toString())
                .build();
        return TechniqueFabric.service().cast(player.getUUID(), request);
    }
}
