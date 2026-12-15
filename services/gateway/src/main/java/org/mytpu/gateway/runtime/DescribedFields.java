package org.mytpu.gateway.runtime;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.mytpu.tool.api.Classified;
import org.mytpu.tool.api.Sensitivity;
import org.mytpu.tool.api.ToolDescriptor;
import org.springframework.stereotype.Component;

/**
 * Поля ответа инструмента верхнего уровня выходной записи с {@link Classified}. {@link #of} — поля, которые можно
 * выключить у ключа (specs/console-and-connectors, шаг 7а), без {@code PUBLIC}; {@link #allOf} — все поля для показа
 * в консоли, включая публичные. Берутся из описания инструмента, поэтому контракт {@code shared/tool-api} не меняется,
 * а новый личный инструмент получает выбор полей без правок шлюза.
 */
@Component
public class DescribedFields {

    /** Поле ответа и его чувствительность — для консоли. */
    public record Field(String name, Sensitivity sensitivity) {
    }

    private final Map<Class<?>, List<Field>> byType = new ConcurrentHashMap<>();
    private final Map<Class<?>, List<Field>> allByType = new ConcurrentHashMap<>();

    public List<Field> of(ToolDescriptor descriptor) {
        return fields(descriptor, byType, false);
    }

    /** Все поля ответа с {@link Classified}, включая {@code PUBLIC}; для мастера ключей они не выключаются. */
    public List<Field> allOf(ToolDescriptor descriptor) {
        return fields(descriptor, allByType, true);
    }

    private static List<Field> fields(ToolDescriptor descriptor, Map<Class<?>, List<Field>> cache, boolean includePublic) {
        Class<?> output = descriptor.outputType();
        if (output == null || !output.isRecord()) {
            return List.of();
        }
        return cache.computeIfAbsent(output, type -> scan(type, includePublic));
    }

    public boolean has(ToolDescriptor descriptor, String field) {
        return of(descriptor).stream().anyMatch(f -> f.name().equals(field));
    }

    private static List<Field> scan(Class<?> type, boolean includePublic) {
        List<Field> fields = new ArrayList<>();
        for (RecordComponent component : type.getRecordComponents()) {
            Classified classified = component.getAnnotation(Classified.class);
            if (classified != null && (includePublic || classified.value() != Sensitivity.PUBLIC)) {
                fields.add(new Field(component.getName(), classified.value()));
            }
        }
        return List.copyOf(fields);
    }
}
