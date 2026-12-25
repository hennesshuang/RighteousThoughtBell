import com.henry.righteousthoughtbell.Schedule;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Desktop test of the real Schedule.nextEventAfter math (v1.1 model:
 * sequence-start + advance-reminder events; global = Beijing fixed
 * +8, custom = device local via offset provider).
 * Run: tools/run_schedule_test.sh
 */
public class ScheduleTest {

    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final ZoneId TORONTO = ZoneId.of("America/Toronto");
    private static final DateTimeFormatter FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static int failures = 0;
    private static int total = 0;

    /** Toronto offset provider, mirroring the Android layer. */
    private static final Schedule.OffsetProvider TORONTO_OFFSET =
            new Schedule.OffsetProvider() {
                @Override
                public long localOffsetMillisAt(long epochMillis) {
                    return TORONTO.getRules()
                            .getOffset(Instant.ofEpochMilli(epochMillis))
                            .getTotalSeconds() * 1000L;
                }
            };

    private static List<Schedule.Item> defaultGlobals() {
        List<Schedule.Item> items = new ArrayList<Schedule.Item>();
        for (int i = 0; i < Schedule.DEFAULT_GLOBAL_STARTS.length; i++) {
            Schedule.Item item = new Schedule.Item(
                    "global" + i, true, Schedule.DEFAULT_GLOBAL_STARTS[i]);
            item.label = "全球发正念";
            items.add(item);
        }
        return items;
    }

    private static Schedule.Item custom(String id, int hour, int minute) {
        Schedule.Item item =
                new Schedule.Item(id, false, hour * 60 + minute);
        item.label = id;
        return item;
    }

    /**
     * Checks the next event: type (S=start, A=advance) and its Beijing
     * wall time. Toronto time is printed for eyeballing.
     */
    private static void check(String label, ZonedDateTime now,
                              List<Schedule.Item> items,
                              boolean includeAdvance,
                              String expectedType,
                              String expectedBeijing) {
        total++;
        Schedule.Event event = Schedule.nextEventAfter(
                now.toInstant().toEpochMilli(), items,
                TORONTO_OFFSET, includeAdvance);
        String actualType = event == null ? "null"
                : (event.hasStart() ? "S" : "A");
        String actualBeijing = event == null ? "null" : FMT.format(
                ZonedDateTime.ofInstant(
                        Instant.ofEpochMilli(event.timeMillis), BEIJING));
        String actualToronto = event == null ? "null" : FMT.format(
                ZonedDateTime.ofInstant(
                        Instant.ofEpochMilli(event.timeMillis), TORONTO));
        boolean ok = actualType.equals(expectedType)
                && actualBeijing.equals(expectedBeijing);
        if (!ok) {
            failures++;
        }
        System.out.printf("%s %-52s now=%s (%s) -> %s Beijing %s | Toronto %s%s%n",
                ok ? "PASS" : "FAIL", label,
                FMT.format(now), now.getZone().getId(),
                actualType, actualBeijing, actualToronto,
                ok ? "" : "  EXPECTED " + expectedType + " Beijing "
                        + expectedBeijing);
    }

    private static void checkNull(String label, ZonedDateTime now,
                                  List<Schedule.Item> items) {
        total++;
        Schedule.Event event = Schedule.nextEventAfter(
                now.toInstant().toEpochMilli(), items, TORONTO_OFFSET, true);
        boolean ok = event == null;
        if (!ok) {
            failures++;
        }
        System.out.printf("%s %-52s -> %s%n",
                ok ? "PASS" : "FAIL", label,
                event == null ? "null (no alarm)" : "unexpected event");
    }

    public static void main(String[] args) {
        // --- defaults: advance 1 min before each Beijing start ---
        check("Beijing 05:53 -> advance 05:54",
                ZonedDateTime.of(2026, 12, 25, 5, 53, 0, 0, BEIJING),
                defaultGlobals(), true, "A", "2026-12-25 05:54:00");
        check("Beijing 05:54:30 -> start 05:55",
                ZonedDateTime.of(2026, 12, 25, 5, 54, 30, 0, BEIJING),
                defaultGlobals(), true, "S", "2026-12-25 05:55:00");
        check("Beijing exactly 05:55 -> advance 11:54",
                ZonedDateTime.of(2026, 12, 25, 5, 55, 0, 0, BEIJING),
                defaultGlobals(), true, "A", "2026-12-25 11:54:00");
        check("Beijing 06:10 (seq running) -> advance 11:54",
                ZonedDateTime.of(2026, 12, 25, 6, 10, 0, 0, BEIJING),
                defaultGlobals(), true, "A", "2026-12-25 11:54:00");

        // --- midnight crossing: 23:55 start, advance 23:54 ---
        check("Beijing 23:53 -> advance 23:54",
                ZonedDateTime.of(2026, 12, 25, 23, 53, 0, 0, BEIJING),
                defaultGlobals(), true, "A", "2026-12-25 23:54:00");
        check("Beijing 23:56 -> advance next day 05:54",
                ZonedDateTime.of(2026, 12, 25, 23, 56, 0, 0, BEIJING),
                defaultGlobals(), true, "A", "2026-12-26 05:54:00");
        check("Beijing 00:07 -> advance 05:54",
                ZonedDateTime.of(2026, 12, 26, 0, 7, 0, 0, BEIJING),
                defaultGlobals(), true, "A", "2026-12-26 05:54:00");

        // --- Toronto device timezone (EST winter / EDT summer) ---
        check("Toronto EST 12-24 16:53 -> advance (Beijing 05:54)",
                ZonedDateTime.of(2026, 12, 24, 16, 53, 0, 0, TORONTO),
                defaultGlobals(), true, "A", "2026-12-25 05:54:00");
        check("Toronto EDT 07-01 17:53 -> advance (Beijing 05:54)",
                ZonedDateTime.of(2026, 7, 1, 17, 53, 0, 0, TORONTO),
                defaultGlobals(), true, "A", "2026-07-02 05:54:00");

        // --- next-start display mode ignores advance ---
        check("Beijing 05:53, starts only -> start 05:55",
                ZonedDateTime.of(2026, 12, 25, 5, 53, 0, 0, BEIJING),
                defaultGlobals(), false, "S", "2026-12-25 05:55:00");

        // --- edited global time: first sequence moved 05:55 -> 06:30 ---
        List<Schedule.Item> edited = defaultGlobals();
        edited.get(0).startMinute = 6 * 60 + 30;
        check("Edited global 06:30: Beijing 05:53 -> advance 06:29",
                ZonedDateTime.of(2026, 12, 25, 5, 53, 0, 0, BEIJING),
                edited, true, "A", "2026-12-25 06:29:00");
        check("Edited global 06:30: Beijing 06:29:30 -> start 06:30",
                ZonedDateTime.of(2026, 12, 25, 6, 29, 30, 0, BEIJING),
                edited, true, "S", "2026-12-25 06:30:00");

        // --- disabled item skipped ---
        List<Schedule.Item> oneDisabled = defaultGlobals();
        oneDisabled.get(0).enabled = false;
        check("First global disabled: Beijing 05:53 -> advance 11:54",
                ZonedDateTime.of(2026, 12, 25, 5, 53, 0, 0, BEIJING),
                oneDisabled, true, "A", "2026-12-25 11:54:00");

        // --- advance disabled on an item ---
        List<Schedule.Item> noAdvance = defaultGlobals();
        noAdvance.get(0).advanceEnabled = false;
        check("Advance off: Beijing 05:53 -> start 05:55",
                ZonedDateTime.of(2026, 12, 25, 5, 53, 0, 0, BEIJING),
                noAdvance, true, "S", "2026-12-25 05:55:00");

        // --- advance amount edited to 5 minutes ---
        List<Schedule.Item> advance5 = defaultGlobals();
        advance5.get(0).advanceMinutes = 5;
        check("Advance 5min: Beijing 05:49 -> advance 05:50",
                ZonedDateTime.of(2026, 12, 25, 5, 49, 0, 0, BEIJING),
                advance5, true, "A", "2026-12-25 05:50:00");

        // --- custom alarm (Toronto local 15:15) interleaved ---
        List<Schedule.Item> withCustom = defaultGlobals();
        withCustom.add(custom("custom1", 15, 15));
        // Toronto 15:13 EST = Beijing next day 04:13; custom advance
        // 15:14 Toronto (Beijing 04:14) beats global advance 05:54.
        check("Custom 15:15 Toronto: 15:13 -> custom advance",
                ZonedDateTime.of(2026, 12, 25, 15, 13, 0, 0, TORONTO),
                withCustom, true, "A", "2026-12-26 04:14:00");
        check("Custom 15:15 Toronto: 15:14:30 -> custom start",
                ZonedDateTime.of(2026, 12, 25, 15, 14, 30, 0, TORONTO),
                withCustom, true, "S", "2026-12-26 04:15:00");
        // Custom disabled -> falls back to global.
        withCustom.get(4).enabled = false;
        check("Custom disabled: Toronto 15:13 -> global advance",
                ZonedDateTime.of(2026, 12, 25, 15, 13, 0, 0, TORONTO),
                withCustom, true, "A", "2026-12-26 05:54:00");

        // --- custom alarm across Toronto midnight ---
        List<Schedule.Item> customOnly = new ArrayList<Schedule.Item>();
        customOnly.add(custom("late", 0, 10));
        check("Custom 00:10 Toronto: 23:58 -> advance 00:09 local",
                ZonedDateTime.of(2026, 12, 25, 23, 58, 0, 0, TORONTO),
                customOnly, true, "A", "2026-12-26 13:09:00");

        // --- custom alarm on Toronto DST spring-forward day ---
        // 2027-03-14: clocks jump 02:00 -> 03:00 EDT. Custom 07:00
        // local that day = 11:00 UTC = Beijing 19:00.
        List<Schedule.Item> dstCustom = new ArrayList<Schedule.Item>();
        dstCustom.add(custom("morning", 7, 0));
        check("Custom 07:00 on DST day -> start Beijing 19:00",
                ZonedDateTime.of(2027, 3, 14, 6, 0, 0, 0, TORONTO),
                dstCustom, false, "S", "2027-03-14 19:00:00");

        // --- everything disabled -> no event, no alarm ---
        List<Schedule.Item> allOff = defaultGlobals();
        for (int i = 0; i < allOff.size(); i++) {
            allOff.get(i).enabled = false;
        }
        checkNull("All global disabled -> null",
                ZonedDateTime.of(2026, 12, 25, 5, 53, 0, 0, BEIJING),
                allOff);
        checkNull("Empty item list -> null",
                ZonedDateTime.of(2026, 12, 25, 5, 53, 0, 0, BEIJING),
                new ArrayList<Schedule.Item>());

        System.out.println((total - failures) + "/" + total + " passed");
        if (failures > 0) {
            System.out.println(failures + " FAILURE(S)");
            System.exit(1);
        }
        System.out.println("ALL TESTS PASSED");
    }
}
