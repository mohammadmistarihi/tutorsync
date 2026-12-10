// Date helpers shared by the web portal.
//
// Calendar dates ("2026-12-12") must use the device's own timezone, the same
// way the Android app does. Never use toISOString() for a calendar date: it
// gives the UTC date, which in Riyadh is still "yesterday" until 3 AM.

/** Today's date in the device's own timezone, as "YYYY-MM-DD". */
export function todayLocalIso() {
  const d = new Date();
  const yyyy = d.getFullYear();
  const mm = String(d.getMonth() + 1).padStart(2, "0");
  const dd = String(d.getDate()).padStart(2, "0");
  return `${yyyy}-${mm}-${dd}`;
}
