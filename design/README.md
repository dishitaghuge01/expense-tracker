# UI directions

Three directions for quick entry and the home screen, each in light and dark. **None is chosen yet.** The owner picks one, or a mix, before any app code changes. All names and amounts are made up.

| | [Kolam](mockups/kolam.png) | [Masala dabba](mockups/dabba.png) | [Auto meter](mockups/meter.png) |
|---|---|---|---|
| Idea | The month is a doorstep drawing | Each category is a bowl in a spice tin | The month is a ride across a city |
| What the picture says | One dot a day, laid out as a Monday-first calendar. A bigger dot means more spent. Days with expenses are looped, and neighbouring days join. Marigold is today. | A bowl fills as money is spent. Full is the monthly limit; over it, the spice spills. | One building a day, taller for more spent (compressed, so rent does not flatten the rest). A tree is a day with nothing spent. The auto is at today. |
| Moment after saving | The line draws itself around today's dot | A pinch drops into the bowl | The meter digits roll and the auto moves up |
| Type | Eczar | Baloo 2 | Anek Latin |
| Main weakness | The picture shows when, not where, money went | Holds only seven bowls; every own category needs a spice; bowls without a limit have no honest "full" | The boldest look, and yellow is everywhere in quick entry |

The fonts are under the SIL Open Font License, include ₹ and come from families that cover Devanagari. Recheck each licence before bundling.

**The same in all three**

- Amount, then one tap on a category, as now. The date and note stay optional.
- The number pad is part of the box instead of the phone's keyboard, so categories never move or get covered. The phone's keyboard would open only for a note.
- Limits that need attention come before the entries. Other settings move behind the three dots.

**Checked:** drawn at the vivo's size (393 × 870 dp) with contrast, clipping and overlap measured. Quick entry was also tried at 360 × 640 dp: Kolam fits, the other two reach the status bar. **Not checked yet:** 200% text, a screen reader, more than twelve categories, long category names, and real use on the phone.

To redraw the pages, run `node build.mjs` in `mockups` and open the HTML files in a browser. They load their fonts from Google Fonts.
