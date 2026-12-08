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
    return np.asarray(mu, float), np.sqrt(np.maximum(np.asarray(ss, float), 0))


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
