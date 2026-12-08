"""Ordinary kriging (PyKrige) and GP regression (scikit-learn), each returning a mean and a predictive SD
(doc 04 §C.2 rows 5-6). Adopted as default only if spatial CV says so (smart/cv.py)."""
import warnings

import numpy as np

MIN_POINTS = 8


class NotEnoughData(ValueError):
    pass


def _dedupe(xy, z):
    """Average spots at identical coordinates (kriging matrices become singular otherwise)."""
    key = np.round(np.asarray(xy, float), 3)
    uniq, inv = np.unique(key, axis=0, return_inverse=True)
    inv = inv.ravel()
    zz = np.bincount(inv, weights=np.asarray(z, float)) / np.bincount(inv)
    return uniq, zz


def kriging(train_xy, z, query_xy, variogram_model: str = "exponential"):
    from pykrige.ok import OrdinaryKriging
    xy, zz = _dedupe(train_xy, z)
    if len(xy) < MIN_POINTS:
        raise NotEnoughData(f"kriging needs >= {MIN_POINTS} distinct spots, got {len(xy)}")
    if np.ptp(zz) == 0:
        return np.full(len(query_xy), zz[0]), np.zeros(len(query_xy))
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")
        ok = OrdinaryKriging(xy[:, 0], xy[:, 1], zz, variogram_model=variogram_model, nlags=6,
                             enable_plotting=False, verbose=False)
        q = np.asarray(query_xy, float)
        mu, ss = ok.execute("points", q[:, 0], q[:, 1])
        scale = _loo_sd_scale(xy, zz, variogram_model, ok.variogram_model_parameters)
    return np.asarray(mu, float), scale * np.sqrt(np.maximum(np.asarray(ss, float), 0))


SD_COVER = 0.683     # share of errors a Gaussian 1-SD band should hold
LOO_MAX = 30         # leave-one-out checks per fit (spread over the spots) - keeps a fit under a second


def _loo_sd_scale(xy, zz, model, params):
    """PyKrige's automatic variogram fit stretches the range to the floor's width when the signal trends across it,
    so its SD comes out far too wide (92-96 % of held-out errors inside +-1 SD on the demo floor). Leave-one-out on
    the training spots (dropping neighbours within the validation buffer), with the variogram held fixed, gives the
    factor that makes 68 % of errors fall inside."""
    from pykrige.ok import OrdinaryKriging
    from analysis.profiles import load_profile
    buffer_m = load_profile()["validation"]["buffer_m"]      # judged at the distances the map fills in, as in smart/cv.py
    d = np.hypot(xy[:, None, 0] - xy[None, :, 0], xy[:, None, 1] - xy[None, :, 1])
    idx = np.linspace(0, len(xy) - 1, min(LOO_MAX, len(xy))).round().astype(int)
    ratios = []
    for i in np.unique(idx):
        keep = d[i] > buffer_m
        if keep.sum() < MIN_POINTS:
            continue
        m = OrdinaryKriging(xy[keep, 0], xy[keep, 1], zz[keep], variogram_model=model,
                            variogram_parameters=list(params), enable_plotting=False, verbose=False)
        mu, ss = m.execute("points", xy[i:i + 1, 0], xy[i:i + 1, 1])
        sd = float(np.sqrt(max(float(np.asarray(ss)[0]), 0)))
        if sd > 0:
            ratios.append(abs(float(np.asarray(mu)[0]) - zz[i]) / sd)
    return float(np.clip(np.quantile(ratios, SD_COVER), 0.2, 5.0)) if len(ratios) >= 5 else 1.0


def gp(train_xy, z, query_xy, seed: int = 0, restarts: int = 2):
    from sklearn.gaussian_process import GaussianProcessRegressor
    from sklearn.gaussian_process.kernels import ConstantKernel, Matern, WhiteKernel
    xy, zz = np.asarray(train_xy, float), np.asarray(z, float)
    if len(xy) < MIN_POINTS:
        raise NotEnoughData(f"GP needs >= {MIN_POINTS} spots, got {len(xy)}")
    kernel = ConstantKernel(1.0, (1e-2, 1e2)) * Matern(length_scale=5.0, length_scale_bounds=(0.5, 100.0), nu=1.5) \
        + WhiteKernel(noise_level=0.1, noise_level_bounds=(1e-4, 1.0))
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")
        m = GaussianProcessRegressor(kernel=kernel, normalize_y=True, n_restarts_optimizer=restarts, random_state=seed)
        m.fit(xy, zz)
        mu, sd = m.predict(np.asarray(query_xy, float), return_std=True)
    return mu, sd
