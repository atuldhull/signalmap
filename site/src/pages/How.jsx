// How it works: the survey from walk to map, what the colours promise, the thresholds, and what is never stored.
import { bands } from '../lib/signal.js';
import { useStore } from '../lib/store.jsx';

const STEPS = [
  ['Walk the floor with the phone', 'Load the plan, tap where you stand, and walk. After the first straight stretch the dot follows your steps; tap again only if it drifts.'],
  ['The phone records both radios', 'The connected Wi-Fi every 2 seconds, and the serving cell of each SIM (LTE RSRP or 5G SS-RSRP), each tied to where you were.'],
  ['The laptop builds the map', 'Readings are cleaned, grouped into 2 m squares and blended between squares you walked. Squares you did not walk stay blank.'],
  ['Problems are judged on evidence', 'A zone needs several spots before it is called weak, and repeat walks before it is called confirmed. Each method is cross-validated before it is trusted.'],
];

export default function How() {
  const { profile } = useStore();
  const tables = [bands(profile, 'wifi:x'), bands(profile, 'cell:x')];
  return (
    <div className="page how">
      <header className="page-head">
        <h1>How it works</h1>
        <p className="lede">SignalMap turns one walk with an ordinary Android phone into a map of where Wi-Fi and mobile signal are good, weak or missing, and says why.</p>
      </header>
      <ol className="steps">{STEPS.map(([t, d]) => <li key={t}><h3>{t}</h3><p>{d}</p></li>)}</ol>

      <section className="three-states">
        <h2>Three things a square can be</h2>
        <div className="states">
          <div><i className="m" /><h3>Measured</h3><p>A reading was taken within {1.5} m. Drawn in solid colour.</p></div>
          <div><i className="e" /><h3>Estimated</h3><p>Blended from readings up to 5 m away. The colour fades the further the nearest reading is.</p></div>
          <div><i className="u" /><h3>Unknown</h3><p>Nobody walked there. Left blank, and never called a dead zone.</p></div>
        </div>
      </section>

      <section className="thresholds">
        <h2>The thresholds</h2>
        <p className="muted">Wi-Fi and mobile are measured differently, so they have separate scales and are never compared.</p>
        <div className="tgrid">
          {tables.map(b => (
            <table key={b.kind}>
              <caption>{b.title}</caption>
              <tbody>{b.list.map((x, i) => (
                <tr key={x.name}><td><i style={{ background: x.color }} />{x.name}</td>
                  <td className="num">{x.min === -Infinity ? `below ${b.list[i - 1].min}` : `${x.min} dBm and up`}</td></tr>
              ))}</tbody>
              <tfoot><tr><td colSpan="2">{b.source}</td></tr></tfoot>
            </table>
          ))}
        </div>
      </section>

      <section className="limits">
        <h2>Honest limits</h2>
        <ul>
          <li><b>“5G not reported” is the phone, not the network.</b> Many phones on 5G NSA report only the 4G anchor; the map says so instead of calling it a gap.</li>
          <li><b>One walk is a first look.</b> Zones from a single walk carry low confidence until the area is walked again.</li>
          <li><b>Indoors there is no GPS, so position comes from your taps and your steps.</b> In a simulated walk with a noisy compass, steps between taps stayed within about 0.6&nbsp;m (worst 1.1&nbsp;m); a straight line between the same taps was off by 4.8&nbsp;m. Tap again at any corner where the dot drifts.</li>
          <li><b>Android limits Wi-Fi scans to 4 every 2 minutes.</b> The network you are connected to is still read every second; other access points need Developer options → Wi-Fi scan throttling turned off. The app shows this in Settings.</li>
          <li><b>Different phones read differently.</b> A device offset is measured on the Validation tab before two phones' maps are compared.</li>
        </ul>
      </section>

      <section className="privacy">
        <h2>What is never stored</h2>
        <p>No passwords, browsing traffic, IMEI, IMSI or phone numbers. Router and cell IDs are hashed. Walks stay on this laptop.</p>
      </section>
    </div>
  );
}
