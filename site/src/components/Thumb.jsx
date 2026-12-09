// A small still picture of one map: the plan (inverted, like the big map) with the heat over it, in floor metres.
import { useEffect, useRef } from 'react';
import { heatCanvas } from '../lib/signal.js';

const PX_PER_M = 8;

export default function Thumb({ walk, res }) {
  const ref = useRef(null);
  useEffect(() => {
    const cv = ref.current, { geo } = walk, [a, b, c, d, e, g] = geo.f.calibration.affine;
    cv.width = Math.round(geo.wM * PX_PER_M); cv.height = Math.round(geo.hM * PX_PER_M);
    const ctx = cv.getContext('2d');
    const heat = heatCanvas(walk, res, { contours: false });
    const img = new Image();
    let live = true;
    const draw = withPlan => {
      if (!live) return;
      ctx.setTransform(1, 0, 0, 1, 0, 0); ctx.clearRect(0, 0, cv.width, cv.height);
      if (withPlan) {
        ctx.save();
        ctx.setTransform(a * PX_PER_M, d * PX_PER_M, b * PX_PER_M, e * PX_PER_M, c * PX_PER_M, g * PX_PER_M);   // plan pixels -> metres -> canvas
        ctx.filter = 'invert(1) hue-rotate(180deg)'; ctx.globalAlpha = 0.35;
        ctx.drawImage(img, 0, 0);
        ctx.restore();
      }
      ctx.save(); ctx.filter = 'blur(6px)'; ctx.globalAlpha = 0.7; ctx.globalCompositeOperation = 'lighter';
      ctx.drawImage(heat.canvas, 0, 0, heat.wM * PX_PER_M, heat.hM * PX_PER_M); ctx.restore();
      ctx.drawImage(heat.canvas, 0, 0, heat.wM * PX_PER_M, heat.hM * PX_PER_M);
    };
    img.onload = () => draw(true); img.onerror = () => draw(false);
    img.src = walk.imageUrl;
    draw(false);
    return () => { live = false; };
  }, [walk, res]);
  return <canvas ref={ref} className="thumb" style={{ aspectRatio: `${walk.geo.wM} / ${walk.geo.hM}` }} aria-hidden="true" />;
}
