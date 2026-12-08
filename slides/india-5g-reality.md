# India 5G Reality

- **One corridor, two operators.** Walk the same route at the same time with the Jio and Airtel phones.
- **Standalone 5G (SA).** Android can report NR signal measurements directly when the phone and modem expose them.
- **Non-standalone 5G (NSA).** The phone may report LTE anchor measurements while the 5G indicator is visible.
- **“NR not reported.”** The phone supplied no NR measurement for that reading. SignalMap keeps the LTE reading and shows the reporting gap.
- **Shared strength legend.** Read LTE RSRP and NR SS-RSRP with the same SignalMap TRAI 2026 bands.

## Chart for the recorded walk

Place Jio and Airtel side by side on the same corridor view. Label each panel with its observed mode. Show LTE RSRP and NR SS-RSRP as separate readings, with gaps for unavailable NR and one shared dBm legend. Add the run IDs and device models after ingest. Use the Jio SA and Airtel NSA pairing only if the captured modes match it.

## Presenter cue · 45 seconds

“These two phones walked the same corridor at the same time. The mode badges tell us what each phone was connected to. On standalone 5G, a supported phone can give us NR strength and quality directly. In non-standalone mode, Android can show a 5G indicator while providing only the LTE anchor measurements. When that happens, we keep the LTE values and label the NR measurement as unavailable. The same strength legend applies to LTE RSRP and NR SS-RSRP.”

Sources are the [SignalMap technical research](../docs/07_TECHNICAL_REALITY_DEEP_DIVE.md), sections 3–4, 9 and 11, and the recorded sessions once available.
