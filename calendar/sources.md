# Selected calendar source — Manaus 2027

## Active calendar for the first implementation

Use [`manaus-2027.json`](manaus-2027.json), transcribed from the user-provided image **Calendário Manaus 2027** (marked “Internal Information”), as the selected holiday/workplace calendar for **2027**. The user expressly selected this image data for Manaus 2027.

- Treat every date listed in the 2027 image as a non-business date for this selected calendar, including all listed `Dias ponte`.
- Preserve source classifications and record conflicts as notes, but do not override the selected date set with other researched calendars.
- The image lists Tiradentes on both April 21 and April 23; for the selected 2027 calendar, both source-listed dates are excluded from business days, with the April 23 entry retaining `Mudança de feriado` as its source label.
- The image lists Ash Wednesday on February 10 until noon and also as a bridge day. Exclude the whole date for this date-only salary-calendar calculation and preserve the original half-day note for display/audit.
- Calendar coverage is 2027 only. Dates in other years are `outside-coverage` until the user supplies/selects another source.
- This is a user-selected workplace calendar, not a claim that every entry is a statutory holiday or applies to every employer in Manaus.

## Data handling

- Each selected date remains linked to `manaus-2027-source` in the JSON dataset.
- All listed dates, including workplace bridge days and moved dates, are excluded when calculating a 2027 salary business date under this selected calendar.
- If a due date falls outside 2027, return `outside-coverage`; do not switch to a different calendar source or year by assumption.