"""Small statistics helpers (doc 04 §E.4)."""
import math

import numpy as np


def wilson_lb(k: int, n: int, z: float = 1.96) -> float:
    """Lower bound of the Wilson score interval for k successes in n trials. 0 when n == 0."""
    if n <= 0:
        return 0.0
    p = k / n
    denom = 1 + z * z / n
    centre = p + z * z / (2 * n)
    half = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n))
    return max(0.0, (centre - half) / denom)


def median(xs) -> float | None:
    xs = [x for x in xs if x is not None]
    return float(np.median(xs)) if xs else None


def sd(xs) -> float | None:
    xs = [x for x in xs if x is not None]
    return float(np.std(xs, ddof=1)) if len(xs) >= 2 else None


def rmse(err) -> float:
    err = np.asarray(err, dtype=float)
    return float(np.sqrt(np.mean(err ** 2)))
