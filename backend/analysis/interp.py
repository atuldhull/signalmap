"""Interpolators. All take spot positions + spot medians and return (mean, sd) at query points; NaN = no prediction.

idw       w = d^-p over the k nearest spots within R (doc 04 §C.2, row 4)
idw_wall  w = d^-p * gamma^walls_crossed (doc 04 §C.3)
kriging / gp live in smart/models.py (laptop only).
"""
import numpy as np
from scipy.spatial.distance import cdist

from .geometry import wall_crossings

ALGORITHMS = ("idw", "idw_wall", "kriging", "gp")


def idw(train_xy, z, query_xy, p=2.0, k=8, R=None, walls=None, gamma=1.0):
    train_xy, query_xy, z = np.asarray(train_xy, float), np.asarray(query_xy, float), np.asarray(z, float)
    out = np.full(len(query_xy), np.nan)
    if len(train_xy) == 0 or len(query_xy) == 0:
        return out, None
    d = cdist(query_xy, train_xy)
    pen = gamma ** wall_crossings(query_xy, train_xy, walls) if walls is not None and len(walls) and gamma < 1 else 1.0
    order = np.argsort(d, axis=1)[:, :k]
    dk = np.take_along_axis(d, order, axis=1)
    pk = np.take_along_axis(np.broadcast_to(pen, d.shape), order, axis=1)
    zk = z[order]
    ok = np.ones_like(dk, dtype=bool) if R is None else dk <= R
    exact = dk[:, 0] < 1e-9
    w = np.where(ok, pk / np.maximum(dk, 1e-9) ** p, 0.0)
    sw = w.sum(axis=1)
    has = sw > 0
    out[has] = (w[has] * zk[has]).sum(axis=1) / sw[has]
    out[exact] = zk[exact, 0]
    return out, None


def predict(algorithm: str, train_xy, z, query_xy, grid_params: dict, walls, seed: int = 0, use_R: bool = True,
            gp_restarts: int = 2):
    R = grid_params["R"] if use_R else None
    if algorithm == "idw":
        return idw(train_xy, z, query_xy, grid_params["idw_p"], grid_params["idw_k"], R)
    if algorithm == "idw_wall":
        return idw(train_xy, z, query_xy, grid_params["idw_p"], grid_params["idw_k"], R, walls, grid_params["wall_gamma"])
    from smart.models import gp, kriging
    if algorithm == "kriging":
        return kriging(train_xy, z, query_xy)
    if algorithm == "gp":
        return gp(train_xy, z, query_xy, seed=seed, restarts=gp_restarts)
    raise ValueError(f"unknown algorithm {algorithm!r}; expected one of {ALGORITHMS}")
