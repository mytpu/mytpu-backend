package org.mytpu.assistant.router;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mytpu.assistant.normalize.NormalizedQuery;
import org.mytpu.assistant.normalize.QueryNormalizer;

import static org.junit.jupiter.api.Assertions.*;

class IntentRouterTest {

    private QueryNormalizer normalizer;
    private IntentRouter router;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-01T05:00:00Z"), ZoneId.of("Asia/Tomsk"));
        normalizer = new QueryNormalizer(fixedClock);
        router = new IntentRouter();
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @DisplayName("Маршрутизация типовых вопросов из eval/questions.jsonl")
    @CsvSource(value = {
            "как получить справку об обучении | DOCS_HOWTO",
            "где взять справку о том что я студент тпу | DOCS_HOWTO",
            "нужна справка о стипендии куда обращаться | DOCS_HOWTO",
            "потерял студенческий как восстановить студак | DOCS_HOWTO",
            "как получить дубликат диплома тпу | DOCS_HOWTO",
            "как перевестись с платки на бюджет | DOCS_HOWTO",
            "как восстановиться в политех если ушел по собственному | DOCS_HOWTO",
            "как взять академ по состоянию здоровья | DOCS_HOWTO",
            "как отчислиться по собственному желанию сколько ждать приказ | DOCS_HOWTO",
            "когда приходит стипендия в политехе даты | DOCS_HOWTO",
            "куда подавать заявление на материальную помощь студентам | DOCS_HOWTO",
            "где находится отдел студенческих общежитий тпу телефон | DOCS_HOWTO",
            "как поменять пароль от учетки тпу | DOCS_HOWTO",
            "не могу зайти в мудл что делать если заблокировали | DOCS_HOWTO",
            "до какого числа нужно оплатить обучение за семестр | DOCS_HOWTO",
            "где в тпу комната матери и ребенка | DOCS_HOWTO",
            "где находится 10 корпус тпу | ROOM_WHERE",
            "где главный корпус политеха | ROOM_WHERE",
            "подскажите адрес 2 корпуса тпу | ROOM_WHERE",
            "где 8 корпус политеха | ROOM_WHERE",
            "где 19 корпус политеха | ROOM_WHERE",
            "где 20 корпус тпу | ROOM_WHERE",
            "где 403 аудитория в 10 корпусе | ROOM_WHERE",
            "где находится единый деканат адрес и кабинет | ROOM_WHERE",
            "где находится бассейн политехник | ROOM_WHERE",
            "какой адрес у международного культурного центра мкц тпу | ROOM_WHERE",
            "где библиотека нтб тпу | ROOM_WHERE",
            "где кибернетический центр политеха | ROOM_WHERE",
            "расписание группы 8к31 | SCHEDULE",
            "покажи расписание 08-31 | SCHEDULE",
            "где посмотреть расписание занятий тпу | SCHEDULE",
            "расписание пар 1б31 на завтра | SCHEDULE",
            "расписание занятий 5а11 на неделю | SCHEDULE",
            "где найти расписание преподавателя стрижак | SCHEDULE",
            "где найти календарный график учебного процесса | SCHEDULE",
            "расписание экзаменов группы 4б21 | SCHEDULE",
            "когда начинается сессия у студентов | SCHEDULE",
            "привет | GREETING",
            "ghbdtn | GREETING",
            "здравствуйте | GREETING",
            "добрый день бот политеха | GREETING",
            "хай как дела | GREETING",
            "добрый вечер подскажи пожалуйста | GREETING",
            "кто ты | GREETING",
            "спасибо | GREETING",
            "кто победит на выборах президента в сша | OTHER",
            "какой рецепт теста для домашней пиццы | OTHER",
            "посоветуй хороший фантастический фильм на вечер | OTHER",
            "какой курс биткоина к доллару на бирже | OTHER",
            "расскажи анекдот про преподавателя и студента | OTHER",
            "что лучше купить айфон 15 или самсунг с24 | OTHER",
            "какая погода будет в Париже на следующей неделе | OTHER"
    }, delimiter = '|')
    void shouldRouteQuestionsToExpectedIntents(String question, Intent expectedIntent) {
        NormalizedQuery query = normalizer.normalize(question);
        Route route = router.route(query);

        assertEquals(expectedIntent, route.intent(), "Неверный интент для: " + question);
        assertTrue(route.isConfident(), "Уверенность должна быть >= 0.8 для: " + question);
    }

    @Test
    @DisplayName("Контекстный вопрос «а завтра?» наследует группу из прошлых слотов")
    void shouldRouteFollowUpWithContextSlots() {
        NormalizedQuery query = normalizer.normalize("а завтра?");
        Map<String, String> contextSlots = Map.of("group", "8К31");

        Route route = router.route(query, contextSlots);

        assertEquals(Intent.SCHEDULE, route.intent());
        assertEquals("8К31", route.slots().get("group"));
        assertEquals("2026-11-02", route.slots().get("date"));
        assertEquals("8К31", route.slots().get("query"));
        assertTrue(route.isDirectEligible());
    }

    @Test
    @DisplayName("Контекстный вопрос «а завтра?» наследует преподавателя")
    void shouldInheritTeacherInFollowUp() {
        NormalizedQuery query = normalizer.normalize("а завтра?");
        Map<String, String> contextSlots = Map.of("teacher", "Стрижак");

        Route route = router.route(query, contextSlots);

        assertEquals(Intent.SCHEDULE, route.intent());
        assertEquals("Стрижак", route.slots().get("teacher"));
        assertEquals("2026-11-02", route.slots().get("date"));
        assertEquals("Стрижак", route.slots().get("query"));
        assertTrue(route.isDirectEligible());
    }

    @Test
    @DisplayName("«расписание Береговенко» — фамилия преподавателя без слова «преподаватель»")
    void shouldRecognizeTeacherSurnameInSchedule() {
        Route route = router.route(normalizer.normalize("расписание Береговенко"));

        assertEquals(Intent.SCHEDULE, route.intent());
        assertEquals("Береговенко", route.slots().get("teacher"));
        assertEquals("Береговенко", route.slots().get("query"));
        assertTrue(route.isDirectEligible());
    }

    @Test
    @DisplayName("Фамилия с «преподавателя» и в нижнем регистре распознаётся одинаково")
    void shouldRecognizeTeacherWithAndWithoutTitle() {
        Route withTitle = router.route(normalizer.normalize("расписание преподавателя Береговенко"));
        Route lowerCase = router.route(normalizer.normalize("расписание береговенко"));

        assertEquals("Береговенко", withTitle.slots().get("teacher"));
        assertEquals("Береговенко", withTitle.slots().get("query"));
        assertEquals("Береговенко", lowerCase.slots().get("teacher"));
        assertEquals("Береговенко", lowerCase.slots().get("query"));
    }

    @Test
    @DisplayName("«расписание Береговенко И.И.» сохраняет инициалы")
    void shouldKeepTeacherInitials() {
        Route route = router.route(normalizer.normalize("расписание Береговенко И.И."));

        assertEquals("Береговенко И.И.", route.slots().get("teacher"));
        assertEquals("Береговенко И.И.", route.slots().get("query"));
    }

    @Test
    @DisplayName("«Расписание Ефремовой Оксаны» — фамилия с именем в родительном падеже")
    void shouldRecognizeTeacherNameInGenitive() {
        Route route = router.route(normalizer.normalize("Расписание Ефремовой Оксаны"));

        assertEquals(Intent.SCHEDULE, route.intent());
        assertEquals("Ефремовой Оксаны", route.slots().get("teacher"));
        assertEquals("Ефремовой Оксаны", route.slots().get("query"));
    }

    @Test
    @DisplayName("«Какое завтра расписание» без группы и преподавателя просит уточнить")
    void shouldAskToClarifyScheduleWithoutTarget() {
        Route route = router.route(normalizer.normalize("Какое завтра расписание"));

        assertEquals(Intent.CLARIFY, route.intent());
        assertTrue(route.isDirectEligible());
        assertEquals("schedule", route.slots().get("await"));
        assertEquals("2026-11-02", route.slots().get("date"));
        assertNull(route.slots().get("query"));
        assertTrue(route.tools().isEmpty());

        Route show = router.route(normalizer.normalize("Покажи расписание"));
        assertEquals(Intent.CLARIFY, show.intent());
    }

    @Test
    @DisplayName("Ответ на уточнение: группа или фамилия снова ведёт к расписанию")
    void shouldContinueScheduleAfterClarify() {
        Map<String, String> context = Map.of("await", "schedule");

        Route group = router.route(normalizer.normalize("8к31"), context);
        assertEquals(Intent.SCHEDULE, group.intent());
        assertEquals("8К31", group.slots().get("group"));
        assertEquals("8К31", group.slots().get("query"));

        Route teacher = router.route(normalizer.normalize("Ефремова"), context);
        assertEquals(Intent.SCHEDULE, teacher.intent());
        assertEquals("Ефремова", teacher.slots().get("teacher"));
        assertEquals("Ефремова", teacher.slots().get("query"));

        Route unrelated = router.route(normalizer.normalize("какой курс биткоина к доллару на бирже"), context);
        assertEquals(Intent.OTHER, unrelated.intent());
    }

    @Test
    @DisplayName("Регрессия: слова о расписании не становятся фамилией")
    void shouldNotTreatScheduleWordsAsTeacher() {
        Route study = router.route(normalizer.normalize("где посмотреть расписание занятий тпу"));
        assertNull(study.slots().get("teacher"));
        assertEquals("расписание занятий", study.slots().get("query"));

        Route bells = router.route(normalizer.normalize("расписание звонков"));
        assertNull(bells.slots().get("teacher"));
        assertEquals("расписание занятий", bells.slots().get("query"));

        Route vacations = router.route(normalizer.normalize("расписание каникул"));
        assertNull(vacations.slots().get("teacher"));
        assertEquals("расписание занятий", vacations.slots().get("query"));

        Route week = router.route(normalizer.normalize("расписание недели"));
        assertNull(week.slots().get("teacher"));
        assertEquals("расписание занятий", week.slots().get("query"));
    }

    @Test
    @DisplayName("Регрессия: группа, дата и особая тема расписания не дают фамилию")
    void shouldKeepGroupDateAndSpecialScheduleQueries() {
        Route group = router.route(normalizer.normalize("расписание пар 1б31 на завтра"));
        assertEquals("1Б31", group.slots().get("group"));
        assertEquals("1Б31", group.slots().get("query"));
        assertNull(group.slots().get("teacher"));
        assertEquals("2026-11-02", group.slots().get("date"));

        Route exams = router.route(normalizer.normalize("расписание экзаменов группы 4б21"));
        assertEquals("4Б21", exams.slots().get("group"));
        assertEquals("4Б21", exams.slots().get("query"));
        assertNull(exams.slots().get("teacher"));

        Route session = router.route(normalizer.normalize("когда начинается сессия у студентов"));
        assertNull(session.slots().get("teacher"));
        assertEquals("сессия", session.slots().get("query"));

        Route calendar = router.route(normalizer.normalize("где найти календарный график учебного процесса"));
        assertNull(calendar.slots().get("teacher"));
        assertEquals("календарный график", calendar.slots().get("query"));
    }

    @Test
    @DisplayName("Контекстный вопрос об аудитории наследует корпус")
    void shouldInheritBuildingInFollowUp() {
        NormalizedQuery query = normalizer.normalize("а ауд 403б?");
        Map<String, String> contextSlots = Map.of("building", "10");

        Route route = router.route(query, contextSlots);

        assertEquals(Intent.ROOM_WHERE, route.intent());
        assertEquals("10", route.slots().get("building"));
        assertEquals("403б", route.slots().get("room"));
        // Поиск расписания понимает номер аудитории, а не «403б 10 корпус» (проба на стенде 06.11)
        assertEquals("403Б", route.slots().get("query"));
        assertTrue(route.isDirectEligible());
    }

    @Test
    @DisplayName("«где 10-й корпус» — корпус 10 и запрос в форме расписания ТПУ")
    void shouldRecognizeOrdinalBuilding() {
        Route route = router.route(normalizer.normalize("где 10-й корпус"), Map.of());

        assertEquals(Intent.ROOM_WHERE, route.intent());
        assertEquals("10", route.slots().get("building"));
        assertEquals("Учебный корпус № 10", route.slots().get("query"));
    }

    @Test
    @DisplayName("Контекстный вопрос о корпусе наследует аудиторию")
    void shouldInheritRoomInFollowUp() {
        NormalizedQuery query = normalizer.normalize("а в 10 корпусе?");
        Map<String, String> contextSlots = Map.of("room", "403б");

        Route route = router.route(query, contextSlots);

        assertEquals(Intent.ROOM_WHERE, route.intent());
        assertEquals("10", route.slots().get("building"));
        assertEquals("403б", route.slots().get("room"));
        assertEquals("403Б", route.slots().get("query"));
        assertTrue(route.isDirectEligible());
    }

    @Test
    @DisplayName("Проверка признака прямого пути (isDirectEligible)")
    void shouldCheckDirectEligible() {
        NormalizedQuery roomQuery = normalizer.normalize("где 10 корпус");
        Route roomRoute = router.route(roomQuery);
        assertTrue(roomRoute.isDirectEligible());

        NormalizedQuery greetingQuery = normalizer.normalize("привет");
        Route greetingRoute = router.route(greetingQuery);
        assertTrue(greetingRoute.isDirectEligible());

        NormalizedQuery docsQuery = normalizer.normalize("как получить справку об обучении");
        Route docsRoute = router.route(docsQuery);
        assertFalse(docsRoute.isDirectEligible(), "DOCS_HOWTO в части А идёт через модель");
    }
}
