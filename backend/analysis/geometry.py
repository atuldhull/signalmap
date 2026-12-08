"""Floor geometry: grid, masks, wall crossings, outdoor projection. All coordinates are metres in the floor frame."""
import math
from dataclasses import dataclass, field

import numpy as np
import shapely
from shapely.geometry import Polygon

EARTH_R = 6_371_008.8


@dataclass
class Floor:
    floor_id: str | None
    accessible: Polygon | None = None
    walls: np.ndarray = field(default_factory=lambda: np.zeros((0, 4)))  # rows: x1, y1, x2, y2
    rooms: list[tuple[str, Polygon]] = field(default_factory=list)

    @staticmethod
    def from_session(floor: dict | None) -> "Floor":
        if not floor:
            return Floor(None)
        segs = []
        for line in floor.get("walls", []):
            for (x1, y1), (x2, y2) in zip(line[:-1], line[1:]):
                segs.append((x1, y1, x2, y2))
        rooms = [(r["id"], Polygon(r["poly"])) for r in floor.get("rooms", [])]
        return Floor(floor["floor_id"], Polygon(floor["accessible_area"]),
                     np.array(segs, dtype=float).reshape(-1, 4), rooms)

    def room_of(self, xy: np.ndarray) -> np.ndarray:
        """Room id per point ('' when in no room)."""
        out = np.full(len(xy), "", dtype=object)
        for rid, poly in self.rooms:
            out[shapely.contains_xy(poly, xy[:, 0], xy[:, 1])] = rid
        return out


def wall_crossings(a: np.ndarray, b: np.ndarray, walls: np.ndarray) -> np.ndarray:
    """Number of wall segments properly crossed by each segment a[i] -> b[j]. Returns (len(a), len(b))."""
    m, n = len(a), len(b)
    if len(walls) == 0 or m == 0 or n == 0:
        return np.zeros((m, n), dtype=int)
    ax, ay = a[:, 0][:, None, None], a[:, 1][:, None, None]
    bx, by = b[:, 0][None, :, None], b[:, 1][None, :, None]
    cx, cy, dx, dy = (walls[:, i][None, None, :] for i in range(4))

    def orient(px, py, qx, qy, rx, ry):
        return (qx - px) * (ry - py) - (qy - py) * (rx - px)

    o1 = orient(ax, ay, bx, by, cx, cy)
    o2 = orient(ax, ay, bx, by, dx, dy)
    o3 = orient(cx, cy, dx, dy, ax, ay)
    o4 = orient(cx, cy, dx, dy, bx, by)
    hit = (o1 * o2 < 0) & (o3 * o4 < 0)
    return hit.sum(axis=2)


@dataclass
class Grid:
    cell_m: float
    xs: np.ndarray  # cell centres, x
    ys: np.ndarray  # cell centres, y
    inside: np.ndarray  # bool mask (len = nx*ny), True where the centre is in the accessible area

    @property
    def centres(self) -> np.ndarray:
        gx, gy = np.meshgrid(self.xs, self.ys)
        return np.column_stack([gx.ravel(), gy.ravel()])


def make_grid(floor: Floor, spots_xy: np.ndarray, cell_m: float, pad_m: float) -> Grid:
    """Cell centres at (i + 0.5) * cell_m (results report the top-left corner). Extent = accessible area, else spots + pad."""
    if floor.accessible is not None:
        x0, y0, x1, y1 = floor.accessible.bounds
    elif len(spots_xy):
        x0, y0 = spots_xy.min(axis=0) - pad_m
        x1, y1 = spots_xy.max(axis=0) + pad_m
    else:
        x0 = y0 = x1 = y1 = 0.0
    i0, i1 = math.floor(x0 / cell_m), math.ceil(x1 / cell_m)
    j0, j1 = math.floor(y0 / cell_m), math.ceil(y1 / cell_m)
    xs = (np.arange(i0, max(i1, i0 + 1)) + 0.5) * cell_m
    ys = (np.arange(j0, max(j1, j0 + 1)) + 0.5) * cell_m
    gx, gy = np.meshgrid(xs, ys)
    if floor.accessible is not None:
        inside = shapely.contains_xy(floor.accessible, gx.ravel(), gy.ravel())
    else:
        inside = np.ones(gx.size, dtype=bool)
    return Grid(cell_m, xs, ys, inside)


def project(lat: np.ndarray, lon: np.ndarray, origin: tuple[float, float]) -> np.ndarray:
    """Local equirectangular projection to metres around origin (lat0, lon0). Error < 0.1 % over a campus."""
    lat0, lon0 = origin
    x = np.radians(lon - lon0) * EARTH_R * math.cos(math.radians(lat0))
    y = np.radians(lat - lat0) * EARTH_R
    return np.column_stack([x, y])
