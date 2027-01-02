# UI directions

Four directions for quick entry and the home screen, each in light and dark. **The owner chose Auto meter on 30 December 2026.** The family pages below were approved the same day. Quick entry is built in app 0.12.0, the home screen in 0.13.0, the family pages in 0.14.0, and the other pages and pop-up windows in 0.15.0. All names and amounts are made up.

| | [Kolam](mockups/kolam.png) | [Masala dabba](mockups/dabba.png) | [Auto meter](mockups/meter.png) | [Mumbai Local](mockups/local.png) |
|---|---|---|---|---|
| Idea | The month is a doorstep drawing | Each category is a bowl in a spice tin | The month is a ride across a city | The month is a train, one coach a week |
| What the picture says | One dot a day, laid out as a Monday-first calendar. A bigger dot means more spent. Days with expenses are looped, and neighbouring days join. Marigold is today. | A bowl fills as money is spent. Full is the monthly limit; over it, the spice spills. | One building a day, taller for more spent (compressed, so rent does not flatten the rest). One lit window is one expense. A tree is a day with nothing spent. The auto is at today. | Between two doors is a day, in columns from Monday to Sunday. One lit window is one expense, brighter for a bigger one. This week stands at the platform with its cab at today; earlier weeks wait on the tracks behind. |
| Moment after saving | The line draws itself around today's dot | A pinch drops into the bowl | The meter digits roll, a window lights up and the auto moves up | The indicator changes and a window lights up in today's part of the train |
| Type | Eczar | Baloo 2 | Anek Latin | Mukta, and lamps drawn for the indicator |
| Main weakness | The picture shows when, not where, money went | Holds only seven bowls; every own category needs a spice; bowls without a limit have no honest "full" | The boldest look, and yellow is everywhere in quick entry; one window is too small to tap, so a tap would open the day | Shows how often better than how much: rent is one bright window. More than eight expenses a day need smaller windows |

The fonts are under the SIL Open Font License, include ₹ and come from families that cover Devanagari. Recheck each licence before bundling.

**The same in all four**

- Amount, then one tap on a category, as now. The date and note stay optional.
- The number pad is part of the box instead of the phone's keyboard, so categories never move or get covered. The phone's keyboard would open only for a note.
- Limits that need attention come before the entries. Other settings move behind the three dots.

**Checked:** drawn at the vivo's size (393 × 870 dp) with contrast, clipping and overlap measured. Quick entry was also tried at 360 × 640 dp: All fit except Masala dabba, which reaches the status bar. Auto meter gives up a little height there. **Not checked yet:** 200% text, a screen reader, more than twelve categories, long category names, and real use on the phone.

## Family pages, waiting for approval

[Drawn in the Auto meter style](mockups/meter-family.png), on what the app already does:

- **Mine and Family** are two sides of the home screen. Family shows the same city for shared expenses only. Someone not in a family gets “Start a family” or “Join with a code” there.
- **Each person has a colour**, yellow always being you. Their expenses light windows in it. Lists always give the name too, so nothing depends on colour alone except the small windows in the city. More than three people need more colours.
- **Share** sits next to the note in quick entry, so the box does not grow. It stays off for every new expense; the picture shows it on.
- **The code** is shown on a meter. Tapping the people opens this page.
- **Leaving:** the person who started the family is told on the page that they can only leave last, before tapping anything.
- **No internet:** what is waiting is counted at the top and marked in the list.

Also checked at 360 × 640 dp with “September”, the longest month name. New compared with the app: what each person shared in the month, added up on the phone from the shared expenses.

To redraw the pages, run `node build.mjs` in `mockups` and open the HTML files in a browser. They load their fonts from Google Fonts.
