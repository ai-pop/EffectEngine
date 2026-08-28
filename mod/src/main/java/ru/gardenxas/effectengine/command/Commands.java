package ru.gardenxas.effectengine.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import java.util.List;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.fml.loading.FMLPaths;
import ru.gardenxas.effectengine.data.EffectDef;
import ru.gardenxas.effectengine.data.Loader;
import ru.gardenxas.effectengine.data.RuntimeData;
import ru.gardenxas.effectengine.data.Trigger;
import ru.gardenxas.effectengine.data.ValidationReport;
import ru.gardenxas.effectengine.service.Classifier;
import ru.gardenxas.effectengine.service.EffectApplier;
import ru.gardenxas.effectengine.service.EffectService;

/**
 * Административные команды. Всё, что нужно для настройки без перезапуска и без чтения логов.
 *
 * <p>{@code armor} и {@code explain} отвечают на два вопроса, которые возникают первыми:
 * «почему на мне посчиталась тяжёлая броня» и «почему не сработал триггер».
 */
public final class Commands {

    private Commands() {
    }

    private static LiteralArgumentBuilder<CommandSourceStack> lit(String name) {
        return net.minecraft.commands.Commands.literal(name);
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        var root = lit("effectengine").requires(s -> s.hasPermission(2));

        root.then(lit("reload").executes(Commands::reload))
            .then(lit("validate").executes(Commands::validate))
            .then(lit("data").executes(c -> text(c, service().data().describe())))
            .then(lit("armor").executes(c -> armor(c, c.getSource().getPlayerOrException()))
                .then(net.minecraft.commands.Commands.argument("target", EntityArgument.entity())
                    .executes(c -> armor(c, living(c)))))
            .then(lit("explain").executes(c -> explain(c, c.getSource().getPlayerOrException()))
                .then(net.minecraft.commands.Commands.argument("target", EntityArgument.entity())
                    .executes(c -> explain(c, living(c)))))
            .then(lit("immunity").executes(c -> immunity(c, c.getSource().getPlayerOrException()))
                .then(net.minecraft.commands.Commands.argument("target", EntityArgument.entity())
                    .executes(c -> immunity(c, living(c)))))
            .then(lit("effects").executes(Commands::effects))
            .then(lit("triggers").executes(Commands::triggers));

        d.register(root);
    }

    // ------------------------------------------------------------------ handlers

    private static int reload(CommandContext<CommandSourceStack> c) {
        EffectService.ReloadResult result = service().reload();
        String report = result.report().format();
        c.getSource().sendSuccess(() -> Component.literal(result.message()
                + (report.isBlank() ? "" : "\n" + report)), true);
        return result.ok() ? 1 : 0;
    }

    private static int validate(CommandContext<CommandSourceStack> c) {
        ValidationReport report = Loader.validate(FMLPaths.CONFIGDIR.get());
        c.getSource().sendSuccess(() -> Component.literal(report.format()), false);
        return report.ok() ? 1 : 0;
    }

    /** Показывает, как движок увидел броню цели, включая голоса по слотам. */
    private static int armor(CommandContext<CommandSourceStack> c, LivingEntity target) {
        RuntimeData data = service().data();
        Classifier.ArmorResult result = Classifier.armor(target, data);
        StringBuilder sb = new StringBuilder();
        sb.append("Броня ").append(target.getName().getString()).append(": ")
                .append(result.armorClass()).append('\n');
        sb.append("  политика: ").append(data.armor().mixedPolicy().name().toLowerCase(Locale.ROOT))
                .append('\n');
        result.perSlot().forEach((slot, cls) -> sb.append("  ").append(slot).append(": ").append(cls)
                .append("  (вес ").append(data.armor().slotWeight(slot)).append(")\n"));
        sb.append("  голоса: ").append(result.votes()).append('\n');
        sb.append("  ").append(result.explanation()).append('\n');
        sb.append("  шансы по триггерам:\n");
        for (Trigger t : data.triggers()) {
            if (t.enabled()) {
                sb.append("    ").append(t.name()).append(": ")
                        .append(String.format(Locale.ROOT, "%.1f%%",
                                t.chanceFor(result.armorClass()) * 100)).append('\n');
            }
        }
        return text(c, sb.toString());
    }

    /** Разбор последнего попадания по цели. */
    private static int explain(CommandContext<CommandSourceStack> c, LivingEntity target) {
        List<String> log = service().triggers().explain(target.getUUID());
        if (log.isEmpty()) {
            return text(c, "Нет данных. Включите debug_log в metadata.json и ударьте цель.");
        }
        StringBuilder sb = new StringBuilder("Последнее попадание по ")
                .append(target.getName().getString()).append(":\n");
        for (String line : log) {
            sb.append("  ").append(line).append('\n');
        }
        return text(c, sb.toString());
    }

    private static int immunity(CommandContext<CommandSourceStack> c, LivingEntity target) {
        StringBuilder sb = new StringBuilder("Иммунитеты ").append(target.getName().getString())
                .append(":\n");
        boolean any = false;
        for (String id : service().data().effectOrder()) {
            EffectDef def = service().data().effect(id);
            String group = EffectApplier.immunityGroup(def);
            int left = service().immunity().remaining(target.getUUID(), group);
            if (left > 0) {
                any = true;
                sb.append("  ").append(group).append(": ")
                        .append(String.format(Locale.ROOT, "%.1f с", left / 20.0)).append('\n');
            }
        }
        return text(c, any ? sb.toString() : "Активных иммунитетов нет.");
    }

    private static int effects(CommandContext<CommandSourceStack> c) {
        RuntimeData data = service().data();
        StringBuilder sb = new StringBuilder("Эффекты (" + data.effects().size() + "):\n");
        for (String id : data.effectOrder()) {
            EffectDef def = data.effect(id);
            sb.append("  ").append(id).append("  стадий=").append(def.stages().size())
                    .append(", политика=").append(def.reapply().policy().name().toLowerCase(Locale.ROOT))
                    .append(", иммунитет=").append(def.immunity().afterExpireTicks() / 20.0).append(" с")
                    .append(", молоко=").append(def.curableByMilk() ? "да" : "нет").append('\n');
            for (int i = 0; i < def.stages().size(); i++) {
                EffectDef.Stage s = def.stages().get(i);
                sb.append("      [").append(i).append("] ").append(s.name())
                        .append("  ").append(s.durationTicks() / 20.0).append(" с, поведений: ")
                        .append(s.behaviors().size()).append('\n');
            }
        }
        return text(c, sb.toString());
    }

    private static int triggers(CommandContext<CommandSourceStack> c) {
        RuntimeData data = service().data();
        StringBuilder sb = new StringBuilder("Триггеры (" + data.triggers().size() + "):\n");
        for (Trigger t : data.triggers()) {
            sb.append("  ").append(t.enabled() ? "" : "(off) ").append(t.name())
                    .append("  ").append(t.event().name().toLowerCase(Locale.ROOT))
                    .append(" [").append(t.weaponClass().isEmpty() ? "любое" : t.weaponClass())
                    .append("] -> ").append(t.effectId()).append('\n');
            for (String cls : data.armor().order()) {
                sb.append("      ").append(cls).append(": ")
                        .append(String.format(Locale.ROOT, "%.0f%%", t.chanceFor(cls) * 100))
                        .append('\n');
            }
        }
        return text(c, sb.toString());
    }

    // ------------------------------------------------------------------ helpers

    private static EffectService service() {
        return EffectService.INSTANCE;
    }

    private static LivingEntity living(CommandContext<CommandSourceStack> c)
            throws CommandSyntaxException {
        var entity = EntityArgument.getEntity(c, "target");
        if (entity instanceof LivingEntity living) {
            return living;
        }
        throw new SimpleCommandExceptionType(
                Component.literal("Цель должна быть живой сущностью")).create();
    }

    private static int text(CommandContext<CommandSourceStack> c, String message) {
        c.getSource().sendSuccess(() -> Component.literal(message), false);
        return 1;
    }
}
