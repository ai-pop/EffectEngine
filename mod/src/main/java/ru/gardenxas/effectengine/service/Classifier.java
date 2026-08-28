package ru.gardenxas.effectengine.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import ru.gardenxas.effectengine.data.ArmorClasses;
import ru.gardenxas.effectengine.data.RuntimeData;
import ru.gardenxas.effectengine.data.WeaponClasses;

/** Перевод игровых объектов в термины пака: класс брони цели и класс оружия атакующего. */
public final class Classifier {

    private Classifier() {
    }

    /** Разбор брони цели с пояснением по слотам — им же питается {@code /effectengine armor}. */
    public record ArmorResult(String armorClass, Map<String, String> perSlot, Map<String, Integer> votes,
                              String explanation) {
    }

    public static ArmorResult armor(LivingEntity entity, RuntimeData data) {
        ArmorClasses ac = data.armor();
        Map<String, String> perSlot = new LinkedHashMap<>();
        Map<String, Integer> votes = new LinkedHashMap<>();

        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        String[] names = {"head", "chest", "legs", "feet"};

        for (int i = 0; i < slots.length; i++) {
            ItemStack stack = entity.getItemBySlot(slots[i]);
            String cls;
            if (stack.isEmpty()) {
                cls = ac.noneClass();
            } else {
                String id = itemId(stack);
                cls = ac.classify(id, tags(stack));
                if (cls == null) {
                    cls = ac.noneClass();
                }
            }
            perSlot.put(names[i], cls);
            votes.merge(cls, ac.slotWeight(names[i]), Integer::sum);
        }

        String result;
        String explanation;
        switch (ac.mixedPolicy()) {
            case CHEST_ONLY -> {
                result = perSlot.get("chest");
                explanation = "chest_only: решает нагрудник (" + result + ")";
            }
            case HIGHEST -> {
                result = highest(perSlot, ac);
                explanation = "highest: самый тяжёлый надетый элемент (" + result + ")";
            }
            case AVERAGE_CHANCE -> {
                // Сам класс здесь не «средний»; усреднение шанса делает TriggerEngine,
                // а сюда возвращаем доминирующий класс для отображения.
                result = winner(votes, ac);
                explanation = "average_chance: шанс усредняется по слотам, показан доминирующий класс";
            }
            default -> {
                result = winner(votes, ac);
                explanation = "weighted_majority: " + votes.entrySet().stream()
                        .map(e -> e.getKey() + "=" + e.getValue())
                        .collect(Collectors.joining(", "));
            }
        }
        return new ArmorResult(result, Map.copyOf(perSlot), Map.copyOf(votes), explanation);
    }

    /** Класс с наибольшей суммой голосов; ничья решается порядком объявления в JSON. */
    private static String winner(Map<String, Integer> votes, ArmorClasses ac) {
        String best = ac.noneClass();
        int bestVotes = -1;
        List<String> order = new ArrayList<>(ac.order());
        order.add(ac.noneClass());
        for (String cls : order) {
            Integer v = votes.get(cls);
            if (v != null && v > bestVotes) {
                bestVotes = v;
                best = cls;
            }
        }
        return best;
    }

    /** «Самый тяжёлый» = объявленный последним в armor_classes.json. */
    private static String highest(Map<String, String> perSlot, ArmorClasses ac) {
        int bestRank = -1;
        String best = ac.noneClass();
        for (String cls : perSlot.values()) {
            int rank = ac.order().indexOf(cls);
            if (rank > bestRank) {
                bestRank = rank;
                best = cls;
            }
        }
        return best;
    }

    /** Взвешенный шанс по слотам — для политики {@code average_chance}. */
    public static double averageChance(ArmorResult armor, RuntimeData data,
                                       java.util.function.ToDoubleFunction<String> chanceOf) {
        double sum = 0;
        int weight = 0;
        for (var e : armor.perSlot().entrySet()) {
            int w = data.armor().slotWeight(e.getKey());
            sum += chanceOf.applyAsDouble(e.getValue()) * w;
            weight += w;
        }
        return weight == 0 ? 0 : sum / weight;
    }

    public static String weapon(ItemStack stack, RuntimeData data) {
        WeaponClasses wc = data.weapons();
        if (stack == null || stack.isEmpty()) {
            return wc.unarmed();
        }
        String cls = wc.classifyItem(itemId(stack), tags(stack));
        return cls == null ? "" : cls;
    }

    public static String projectile(String entityId, ItemStack stack, RuntimeData data) {
        String itemId = stack == null || stack.isEmpty() ? null : itemId(stack);
        Set<String> tags = stack == null || stack.isEmpty() ? Set.of() : tags(stack);
        String cls = data.weapons().classifyProjectile(entityId, itemId, tags);
        return cls == null ? "" : cls;
    }

    public static String itemId(ItemStack stack) {
        return String.valueOf(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    /** Теги предмета в виде строк — по ним матчатся правила вида {@code forge:tools/swords}. */
    public static Set<String> tags(ItemStack stack) {
        Set<String> out = new HashSet<>();
        stack.getTags().forEach(t -> out.add(t.location().toString()));
        return out;
    }
}
