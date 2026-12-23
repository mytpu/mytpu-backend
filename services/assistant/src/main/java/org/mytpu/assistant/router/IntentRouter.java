package org.mytpu.assistant.router;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.mytpu.assistant.normalize.NormalizedQuery;
import org.mytpu.assistant.normalize.Room;
import org.springframework.stereotype.Component;

/**
 * Определение намерения пользователя по нормализованному запросу без вызова модели (specs/assistant/spec.md, шаг 6).
 */
@Component
public class IntentRouter {

    private static final List<String> SCHEDULE_TOOLS = List.of("rasp_find");
    private static final List<String> ROOM_TOOLS = List.of("rasp_find");
    private static final List<String> DOCS_TOOLS = List.of("docs_search");
    /** Предел запроса docs_search на шлюзе. */
    private static final int MAX_QUERY_CHARS = 200;

    /** Без UNICODE_CHARACTER_CLASS граница слова \b не считает кириллицу буквами и русские слова не совпадают. */
    private static final int FLAGS =
            Pattern.UNICODE_CHARACTER_CLASS | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final Pattern BUILDING =
            Pattern.compile("(?:(\\d{1,2})\\s*(?:-?(?:й|го|м|ом))?\\s*корпус[а-яё]*|корпус[а-яё]*\\s*(\\d{1,2}))", FLAGS);
    private static final Pattern TEACHER =
            Pattern.compile("(?:преподавател[а-яё]*|препод[а-яё]*)\\s+([а-яёa-z]+)", FLAGS);

    /** Слова повестки расписания: если они есть, остаток строки не считаем фамилией. */
    private static final Pattern SCHEDULE_TOPIC = Pattern.compile(
            "\\b(?:сесси[а-яё]*|экзамен[а-яё]*|зач[её]т[а-яё]*|звонк[а-яё]*|каникул[а-яё]*|календарн[а-яё]*)\\b",
            FLAGS
    );

    /** Служебные слова запроса о расписании, которые не могут быть фамилией. */
    private static final Pattern SCHEDULE_NOISE = Pattern.compile(
            "\\b(?:расписани[а-яё]*|пар(?:ы|а|у|е)?|заняти[а-яё]*|сесси[а-яё]*|экзамен[а-яё]*|"
            + "зач[её]т[а-яё]*|календарн[а-яё]*|график[а-яё]*|звонк[а-яё]*|каникул[а-яё]*|"
            + "консультаци[а-яё]*|практик[а-яё]*|пересдач[а-яё]*|защит[а-яё]*|лекци[а-яё]*|семинар[а-яё]*|"
            + "лабораторн[а-яё]*|коллоквиум[а-яё]*|контрольн[а-яё]*|аттестаци[а-яё]*|модул[а-яё]*|"
            + "студент[а-яё]*|библиотек[а-яё]*|автобус[а-яё]*|движени[а-яё]*|"
            + "неделя|недели|неделю|неделе|неделей|день|дня|дни|дню|днем|днём|"
            + "сегодня|завтра|послезавтра|вчера|тпу|политех[а-яё]*|университет[а-яё]*|"
            + "преподавател[а-яё]*|препод[а-яё]*|групп[а-яё]*|аудитори[а-яё]*|кабинет[а-яё]*|корпус[а-яё]*|"
            + "следующ[а-яё]*|этой|этом|этого|это|"
            + "где|когда|как|какая|какой|какое|какие|покажи[а-яё]*|показать|посмотреть|найти|найди[а-яё]*|"
            + "подскажи[а-яё]*|скажи[а-яё]*|пожалуйста|можно|есть|мне|нужно|хочу|узнать|дай|выведи[а-яё]*|"
            + "на|в(?!\\.)|во|у(?!\\.)|с(?!\\.)|со|по|для|и(?!\\.)|а(?!\\.)|о(?!\\.)|об|ли)\\b",
            FLAGS
    );

    private static final Pattern PERSON_WORD = Pattern.compile("[а-яё]+(?:-[а-яё]+)?", FLAGS);
    private static final Pattern PERSON_INITIALS = Pattern.compile("(?:[а-яё]{1,2}\\.){1,2}", FLAGS);
    /** Вопрос о том, где/как посмотреть расписание, а не о конкретных занятиях. */
    private static final Pattern SCHEDULE_HOWTO = Pattern.compile(
            "\\b(?:где|как|посмотреть|смотреть|найти|найди[а-яё]*|узнать|ссылка|ссылку|сайт|портал)\\b",
            FLAGS
    );
    private static final Pattern ASKS_SCHEDULE_CONTENT = Pattern.compile(
            "\\b(?:какое|какая|какой|какие|покажи[а-яё]*|показать|дай|выведи[а-яё]*)\\b",
            FLAGS
    );
    /** Остатки, которые не должны становиться фамилией, даже если не попали под {@link #SCHEDULE_NOISE}. */
    private static final Set<String> NAME_STOP_WORDS = Set.of(
            "расписание", "расписания", "пары", "пара", "занятия", "занятий", "сессия", "сессии",
            "экзамен", "экзамены", "экзаменов", "зачет", "зачеты", "зачетов", "график", "звонков",
            "каникулы", "каникул", "неделя", "недели", "неделю", "сегодня", "завтра", "тпу",
            "группа", "группы", "группу", "аудитория", "аудитории", "корпус", "корпуса",
            "практика", "практики", "консультация", "консультации", "пересдача", "пересдачи",
            "защита", "защиты", "вкр", "движение", "движения", "автобус", "автобусы", "автобусов",
            "работа", "работы", "студентов", "студенты", "студента", "начинается", "начинаются",
            "курс", "курса", "курсов", "первого", "второго", "третьего", "четвертого", "пятого"
    );

    private static final Pattern GREETING_ONLY = Pattern.compile(
            "^(?:привет[а-яё]*|здравствуй[а-яё]*|добр(?:ый|ое|ой)\\s+(?:день|утро|вечер|ночи)|хай|салют|спасибо|благодарю|кто ты|ты кто|что ты умеешь|как тебя зовут)(?:\\s.*)?$",
            FLAGS
    );

    private static final Pattern SCHEDULE_KEYWORDS = Pattern.compile(
            "\\b(?:расписани[а-яё]*|пар[ыаеу]?|пары|заняти[а-яё]*|сесси[а-яё]*|экзамен[а-яё]*|зачет[а-яё]*|календарн[а-яё]*\\s+график)\\b",
            FLAGS
    );

    private static final Pattern ROOM_KEYWORDS = Pattern.compile(
            "\\b(?:\\d{1,2}\\s*корпус[а-яё]*|корпус[а-яё]*\\s*\\d{1,2}|главн[а-яё]*\\s+корпус[а-яё]*|\\bгк\\b|"
            + "аудитори[а-яё]*|ауд\\.?|кабинет[а-яё]*|деканат[а-яё]*|бассейн[а-яё]*|мкц\\b|нтб\\b|библиотек[а-яё]*|"
            + "медцентр[а-яё]*|кибернетическ[а-яё]*\\s+центр)\\b",
            FLAGS
    );

    private static final Pattern LOCATION_QUESTION = Pattern.compile(
            "\\b(?:где\\b|как\\s+(?:пройти|дойти)|адрес[а-яё]*|расположен[а-яё]*|находитс[а-яё]*)",
            FLAGS
    );

    private static final Pattern DOCS_KEYWORDS = Pattern.compile(
            "\\b(?:справк[а-яё]*|студенческ[а-яё]*|студак|диплом[а-яё]*|вкр\\b|перевод[а-яё]*|перевестись|"
            + "бюджет[а-яё]*|вакантн[а-яё]*|восстановлен[а-яё]*|восстановиться|академ[а-яё]*|отчислен[а-яё]*|"
            + "отчислиться|отчисли[а-яё]*|стипенди[а-яё]*|стипух[а-яё]*|матпомощ[а-яё]*|материальн[а-яё]*|"
            + "выплат[а-яё]*|общежити[а-яё]*|общаг[а-яё]*|студгородок[а-яё]*|заселен[а-яё]*|проживан[а-яё]*|"
            + "миграционн[а-яё]*|визов[а-яё]*|дактилоскопи[а-яё]*|освидетельствован[а-яё]*|регистраци[а-яё]*|"
            + "дмс\\b|оплат[а-яё]*|оплатить|стоимост[а-яё]*|скидк[а-яё]*|парол[а-яё]*|учетк[а-яё]*|аккаунт[а-яё]*|"
            + "moodle|мудл|задолженност[а-яё]*|пересдач[а-яё]*|долг[а-яё]*|больничн[а-яё]*|ребенк[а-яё]*|"
            + "матер[а-яё]*|брак[а-яё]*|поженил[а-яё]*|отпуск[а-яё]*)\\b",
            FLAGS
    );

    public Route route(NormalizedQuery query) {
        return route(query, Map.of());
    }

    public Route route(NormalizedQuery query, Map<String, String> contextSlots) {
        String raw = query.text() == null ? "" : query.text().trim();
        String lower = raw.toLowerCase(Locale.ROOT);
        Map<String, String> slots = new HashMap<>();

        // 1. Проверка на вопросы о расписании
        boolean hasScheduleKw = SCHEDULE_KEYWORDS.matcher(lower).find();
        boolean hasScheduleContext = query.group().isPresent() || contextSlots.containsKey("group")
                || contextSlots.containsKey("teacher");
        boolean isDateFollowUp = query.date().isPresent() && (lower.startsWith("а ") || lower.contains("завтра") || lower.contains("недел"));
        boolean awaitingSchedule = "schedule".equals(contextSlots.get("await"));

        if (hasScheduleKw || (hasScheduleContext && (isDateFollowUp || query.date().isPresent() || lower.contains("расписан")))) {
            return buildScheduleRoute(query, contextSlots, lower, slots);
        }

        // 2. Проверка на поиск аудитории или корпуса
        boolean hasRoom = query.room().isPresent();
        boolean hasRoomKw = ROOM_KEYWORDS.matcher(lower).find()
                || (LOCATION_QUESTION.matcher(lower).find() && (lower.contains("корпус") || lower.contains("ауд")));
        if (hasRoom || (hasRoomKw && !DOCS_KEYWORDS.matcher(lower).find())) {
            return buildRoomRoute(query, contextSlots, lower, slots);
        }

        // 3. Проверка на документы и регламенты ТПУ
        if (DOCS_KEYWORDS.matcher(lower).find()) {
            slots.put("query", extractCleanQuery(raw));
            return new Route(Intent.DOCS_HOWTO, 0.9, slots, DOCS_TOOLS);
        }

        // 4. Приветствия и общие обращения к боту
        if (GREETING_ONLY.matcher(lower).find()) {
            return new Route(Intent.GREETING, 1.0, slots, List.of());
        }

        // Ответ на уточняющий вопрос о расписании: группа, дата или фамилия преподавателя.
        if (awaitingSchedule && isScheduleClarifyReply(query, lower)) {
            return buildScheduleRoute(query, contextSlots, lower, slots);
        }

        // 5. Остальное — модели с инструментами: вопрос о ТПУ без ключевых слов не должен получать отказ шаблоном.
        // Без модели помощник ищет тот же текст в документах.
        slots.put("query", extractCleanQuery(raw));
        return new Route(Intent.OTHER, 0.9, slots, DOCS_TOOLS);
    }

    private Route buildScheduleRoute(NormalizedQuery query, Map<String, String> contextSlots,
                                     String lower, Map<String, String> slots) {
        query.group().ifPresentOrElse(
                g -> slots.put("group", g),
                () -> {
                    if (contextSlots.containsKey("group")) {
                        slots.put("group", contextSlots.get("group"));
                    }
                }
        );
        query.date().ifPresent(d -> slots.put("date", d.from().toString()));

        String teacher = extractTeacher(lower);
        if (teacher == null && !slots.containsKey("group") && query.date().isEmpty()) {
            teacher = extractScheduleTeacher(lower);
        }
        if (teacher == null && contextSlots.containsKey("teacher") && !slots.containsKey("group")) {
            teacher = contextSlots.get("teacher");
        }
        if (teacher != null) {
            slots.put("teacher", teacher);
            slots.put("query", teacher);
        } else if (slots.containsKey("group")) {
            slots.put("query", slots.get("group"));
        } else if (shouldClarifySchedule(query, lower)) {
            slots.put("await", "schedule");
            return new Route(Intent.CLARIFY, 1.0, slots, List.of());
        } else if (lower.contains("календарн")) {
            slots.put("query", "календарный график");
        } else if (lower.contains("сесси")) {
            slots.put("query", "сессия");
        } else {
            slots.put("query", "расписание занятий");
        }

        return new Route(Intent.SCHEDULE, 0.9, slots, SCHEDULE_TOOLS);
    }

    private static boolean shouldClarifySchedule(NormalizedQuery query, String lower) {
        if (SCHEDULE_TOPIC.matcher(lower).find() || SCHEDULE_HOWTO.matcher(lower).find()) {
            return false;
        }
        // Группа или номер в запросе (в том числе нестандартный код вроде «08-31») — это не пустой вопрос.
        if (lower.matches(".*\\d.*")) {
            return false;
        }
        return query.date().isPresent() || ASKS_SCHEDULE_CONTENT.matcher(lower).find();
    }

    /** Короткий ответ на «уточните группу или фамилию»: группа, дата или имя, а не новый вопрос. */
    private static boolean isScheduleClarifyReply(NormalizedQuery query, String lower) {
        if (query.group().isPresent()) {
            return true;
        }
        if (lower.split("\\s+").length > 3) {
            return false;
        }
        return query.date().isPresent() || extractTeacher(lower) != null || extractScheduleTeacher(lower) != null;
    }

    private Route buildRoomRoute(NormalizedQuery query, Map<String, String> contextSlots,
                                 String lower, Map<String, String> slots) {
        if (query.room().isPresent()) {
            Room r = query.room().get();
            String building = r.building() != null ? r.building() : contextSlots.get("building");
            if (building != null) {
                slots.put("building", building);
            }
            if (r.room() != null) {
                slots.put("room", r.room());
            }
            // Аудитория ищется по номеру, корпус отбирается в DirectAnswerer (см. RaspQuery)
            slots.put("query", r.room() != null ? RaspQuery.room(r.room())
                    : building != null ? RaspQuery.building(building) : "корпус");
        } else {
            String loc = extractLocationName(lower, slots);
            if ((lower.startsWith("а ") || lower.contains("а в ")) && contextSlots.containsKey("room") && !slots.containsKey("room")) {
                String prevRoom = contextSlots.get("room");
                slots.put("room", prevRoom);
                loc = RaspQuery.room(prevRoom);
            }
            slots.put("query", loc.trim());
        }
        return new Route(Intent.ROOM_WHERE, 0.9, slots, ROOM_TOOLS);
    }

    private static String extractLocationName(String lower, Map<String, String> slots) {
        if (lower.contains("главный")) {
            slots.put("building", "ГК");
            return RaspQuery.MAIN_BUILDING;
        }
        if (lower.contains("деканат")) return "Единый деканат";
        if (lower.contains("бассейн")) return "бассейн Политехник";
        if (lower.contains("мкц")) return "МКЦ";
        if (lower.contains("нтб") || lower.contains("библиотек")) return RaspQuery.LIBRARY;
        if (lower.contains("медцентр")) return "Медицинский центр";
        if (lower.contains("кибернетический")) return "Кибернетический центр";

        Matcher m = BUILDING.matcher(lower);
        if (m.find()) {
            String b = m.group(1) != null ? m.group(1) : m.group(2);
            slots.put("building", b);
            return RaspQuery.building(b);
        }
        return "корпус";
    }

    private static String extractTeacher(String lower) {
        Matcher m = TEACHER.matcher(lower);
        if (m.find()) {
            return capitalizeWord(m.group(1));
        }
        if (lower.contains("стрижак")) {
            return "Стрижак";
        }
        return null;
    }

    /**
     * Фамилия без слова «преподаватель»: «расписание Береговенко», «расписание Береговенко И.И.».
     * Срабатывает, только если после удаления слов о расписании и вопросе осталось 1–3 слова кириллицей.
     */
    private static String extractScheduleTeacher(String lower) {
        if (SCHEDULE_TOPIC.matcher(lower).find()) {
            return null;
        }
        String remainder = SCHEDULE_NOISE.matcher(lower).replaceAll(" ")
                .replaceAll("[,;:!?()]+", " ")
                .trim();
        if (remainder.isEmpty()) {
            return null;
        }
        String[] parts = remainder.split("\\s+");
        if (parts.length > 3) {
            return null;
        }
        List<String> name = new ArrayList<>();
        boolean hasWord = false;
        for (String part : parts) {
            String token = part;
            if (!PERSON_INITIALS.matcher(token).matches()) {
                token = token.replaceAll("^\\.+|\\.+$", "");
            }
            if (token.isEmpty() || NAME_STOP_WORDS.contains(token)) {
                return null;
            }
            if (PERSON_INITIALS.matcher(token).matches()) {
                name.add(token);
            } else if (PERSON_WORD.matcher(token).matches()) {
                name.add(token);
                hasWord = true;
            } else {
                return null;
            }
        }
        if (!hasWord) {
            return null;
        }
        return formatPersonName(name);
    }

    private static String formatPersonName(List<String> tokens) {
        StringBuilder result = new StringBuilder();
        for (String token : tokens) {
            if (result.length() > 0) {
                result.append(' ');
            }
            if (PERSON_INITIALS.matcher(token).matches()) {
                result.append(token.toUpperCase(Locale.ROOT));
            } else {
                result.append(capitalizeWord(token));
            }
        }
        return result.toString();
    }

    private static String capitalizeWord(String word) {
        StringBuilder result = new StringBuilder();
        for (String part : word.split("-")) {
            if (result.length() > 0) {
                result.append('-');
            }
            if (!part.isEmpty()) {
                result.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return result.toString();
    }

    private static String extractCleanQuery(String raw) {
        String clean = raw.replaceAll("(?iU)\\b(пожалуйста|подскажи|подскажите|срочно|хочу узнать)\\b", "")
                .replaceAll("\\s+", " ")
                .trim();
        return clean.length() > MAX_QUERY_CHARS ? clean.substring(0, MAX_QUERY_CHARS).trim() : clean;
    }
}
