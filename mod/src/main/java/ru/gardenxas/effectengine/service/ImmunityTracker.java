package ru.gardenxas.effectengine.service;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Окна иммунитета после спадания эффекта.
 *
 * <p>ТЗ требует 12 с иммунитета после оглушения и 5 с после пригвождения — иначе цель можно
 * держать в контроле бесконечно. Ключ — пара «сущность + группа»: по умолчанию группа совпадает
 * с id эффекта, но несколько эффектов могут делить одну группу и, значит, один иммунитет.
 *
 * <p>Время меряется игровым тиком сервера, а не системными часами: пауза одиночной игры или
 * лаг сервера не должны «съедать» иммунитет.
 */
public final class ImmunityTracker {

    private final Map<Key, Long> until = new HashMap<>();
    private long tick;

    private record Key(UUID entity, String group) {
    }

    /** Вызывается раз за серверный тик. Заодно чистит истёкшие записи, чтобы карта не росла. */
    public void tick() {
        tick++;
        if ((tick & 0x7F) != 0) {
            return;
        }
        Iterator<Map.Entry<Key, Long>> it = until.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() <= tick) {
                it.remove();
            }
        }
    }

    public void grant(UUID entity, String group, int ticks) {
        if (ticks <= 0) {
            return;
        }
        Key key = new Key(entity, group);
        long expiry = tick + ticks;
        // Более длинный иммунитет не должен укорачиваться более коротким.
        until.merge(key, expiry, Math::max);
    }

    public boolean immune(UUID entity, String group) {
        Long expiry = until.get(new Key(entity, group));
        return expiry != null && expiry > tick;
    }

    /** Остаток иммунитета в тиках; 0, если его нет. */
    public int remaining(UUID entity, String group) {
        Long expiry = until.get(new Key(entity, group));
        return expiry == null || expiry <= tick ? 0 : (int) (expiry - tick);
    }

    public void clear(UUID entity) {
        until.keySet().removeIf(k -> k.entity().equals(entity));
    }

    public void clearAll() {
        until.clear();
    }

    public long now() {
        return tick;
    }
}
