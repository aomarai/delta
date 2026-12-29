package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * The shape rasterization engine (M10, #225): 18 shape rasterizers
 * writing descriptor ids into a {@link ChunkedBlockRegion}. Each
 * shape is a predicate over relative coordinates; the engine walks
 * the shape's bounding box and writes cells the predicate accepts.
 * Cutout mode writes only the shell (cells with a neighbor outside
 * the predicate). Single-threaded, bounds-checked by the region.
 */
@NullMarked
public final class ShapeRasterizer {

    private ShapeRasterizer() {}

    /** Rasterize one shape into the region. */
    public static void rasterize(ShapeParameters params, ChunkedBlockRegion region) {
        long[] bounds = boundsFor(params);
        long minX = params.cx() - bounds[0];
        long maxX = params.cx() + bounds[1];
        long minY = params.cy() - bounds[2];
        long maxY = params.cy() + bounds[3];
        long minZ = params.cz() - bounds[4];
        long maxZ = params.cz() + bounds[5];
        for (long x = minX; x <= maxX; x++) {
            for (long y = minY; y <= maxY; y++) {
                for (long z = minZ; z <= maxZ; z++) {
                    double dx = x - params.cx();
                    double dy = y - params.cy();
                    double dz = z - params.cz();
                    if (!contains(params, dx, dy, dz)) {
                        continue;
                    }
                    if (!params.cutout() || isSurface(params, dx, dy, dz)) {
                        region.set(x, y, z, params.descriptorId());
                    }
                }
            }
        }
    }

    /** Bounding box offsets {−x, +x, −y, +y, −z, +z} from the center. */
    private static long[] boundsFor(ShapeParameters p) {
        double r = p.radius();
        double h = p.effectiveHeight();
        return switch (p.kind()) {
            case CYLINDER, SUPER_CYLINDER, SUPERELLIPSE, REGULAR_POLYGON, TUBE -> new long[]{
                    ceil(r), ceil(r), ceil(h / 2.0), ceil(h / 2.0), ceil(r), ceil(r)};
            case CONE, PYRAMID -> new long[]{
                    ceil(r), ceil(r), ceil(h / 2.0), ceil(h / 2.0), ceil(r), ceil(r)};
            case TORUS -> new long[]{
                    ceil(r + r / 2.0), ceil(r + r / 2.0),
                    ceil(r / 2.0), ceil(r / 2.0),
                    ceil(r + r / 2.0), ceil(r + r / 2.0)};
            case CAPSULE -> new long[]{
                    ceil(r), ceil(r), ceil(h / 2.0 + r), ceil(h / 2.0 + r), ceil(r), ceil(r)};
            case DISK, PLANE -> new long[]{
                    ceil(r), ceil(r), 0, 0, ceil(r), ceil(r)};
            case SPIRAL -> new long[]{
                    ceil(r + 1), ceil(r + 1), ceil(h / 2.0), ceil(h / 2.0),
                    ceil(r + 1), ceil(r + 1)};
            default -> new long[]{
                    ceil(r), ceil(r), ceil(r), ceil(r), ceil(r), ceil(r)};
        };
    }

    private static long ceil(double v) {
        return (long) Math.ceil(v);
    }

    private static boolean contains(ShapeParameters p, double dx, double dy, double dz) {
        double r = p.radius();
        double h = p.effectiveHeight();
        double e = p.exponent();
        return switch (p.kind()) {
            case SPHERE -> dx * dx + dy * dy + dz * dz <= r * r;
            case CYLINDER -> dx * dx + dz * dz <= r * r && Math.abs(dy) <= h / 2.0;
            case SUPER_CYLINDER -> Math.pow(Math.abs(dx) / r, e) + Math.pow(Math.abs(dz) / r, e) <= 1.0
                    && Math.abs(dy) <= h / 2.0;
            case TORUS -> {
                double tube = p.height() > 0 ? p.height() : r / 2.0;
                double radial = Math.sqrt(dx * dx + dz * dz) - r;
                yield radial * radial + dy * dy <= tube * tube;
            }
            case TUBE -> {
                double sq = dx * dx + dz * dz;
                yield sq <= r * r && sq >= r * r / 4.0 && Math.abs(dy) <= h / 2.0;
            }
            case CAPSULE -> {
                double clampedY = Math.max(-h / 2.0, Math.min(h / 2.0, dy));
                double ddy = dy - clampedY;
                yield dx * dx + ddy * ddy + dz * dz <= r * r;
            }
            case CONE -> {
                double t = (dy + h / 2.0) / h; // 0 at base, 1 at apex
                double radiusAt = r * (1.0 - t);
                yield dx * dx + dz * dz <= radiusAt * radiusAt && t >= 0.0 && t <= 1.0;
            }
            case PYRAMID -> {
                double t = (dy + h / 2.0) / h;
                yield Math.abs(dx) + Math.abs(dz) <= r * (1.0 - t) && t >= 0.0 && t <= 1.0;
            }
            case DISK -> dx * dx + dz * dz <= r * r && dy == 0.0;
            case CUBOID -> Math.abs(dx) <= r && Math.abs(dy) <= h / 2.0 && Math.abs(dz) <= r;
            case REGULAR_POLYGON -> polygonContains(p, dx, dz) && Math.abs(dy) <= h / 2.0;
            case OCTAHEDRON -> Math.abs(dx) + Math.abs(dy) + Math.abs(dz) <= r;
            case DODECAHEDRON -> polyhedronContains(DODECA_FACES, dx, dy, dz, r);
            case ICOSAHEDRON -> polyhedronContains(ICOSA_FACES, dx, dy, dz, r);
            case SPIRAL -> {
                double angle = 2.0 * Math.PI * p.twist() * dy;
                double hx = r * Math.cos(angle);
                double hz = r * Math.sin(angle);
                double ddx = dx - hx;
                double ddz = dz - hz;
                yield ddx * ddx + ddz * ddz <= 1.0 && Math.abs(dy) <= h / 2.0;
            }
            case PLANE -> dy == 0.0 && dx * dx + dz * dz <= r * r;
            case SUPERELLIPSE -> Math.pow(Math.abs(dx) / r, e) + Math.pow(Math.abs(dz) / r, e) <= 1.0
                    && Math.abs(dy) <= h / 2.0;
            case SUPERSPHERE -> Math.pow(Math.abs(dx) / r, e) + Math.pow(Math.abs(dy) / r, e)
                    + Math.pow(Math.abs(dz) / r, e) <= 1.0;
        };
    }

    /** Regular n-gon containment in the XZ plane (circumradius = radius). */
    private static boolean polygonContains(ShapeParameters p, double dx, double dz) {
        int n = p.sides();
        for (int i = 0; i < n; i++) {
            double a0 = 2.0 * Math.PI * i / n;
            double a1 = 2.0 * Math.PI * (i + 1) / n;
            double vx0 = p.radius() * Math.cos(a0);
            double vz0 = p.radius() * Math.sin(a0);
            double vx1 = p.radius() * Math.cos(a1);
            double vz1 = p.radius() * Math.sin(a1);
            // Edge from v0 to v1: point must be on the CCW-inside side.
            double cross = (vx1 - vx0) * (dz - vz0) - (vz1 - vz0) * (dx - vx0);
            if (cross < 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSurface(ShapeParameters p, double dx, double dy, double dz) {
        return !contains(p, dx + 1, dy, dz) || !contains(p, dx - 1, dy, dz)
                || !contains(p, dx, dy + 1, dz) || !contains(p, dx, dy - 1, dz)
                || !contains(p, dx, dy, dz + 1) || !contains(p, dx, dy, dz - 1);
    }

    /** A polyhedron face: unit normal and plane distance d (n·p ≤ d·radius). */
    private static final class Face {
        final double nx;
        final double ny;
        final double nz;
        final double d;

        Face(double nx, double ny, double nz, double d) {
            this.nx = nx;
            this.ny = ny;
            this.nz = nz;
            this.d = d;
        }
    }

    private static final List<Face> ICOSA_FACES = buildIcosaFaces();
    private static final List<Face> DODECA_FACES = buildDodecaFaces();

    private static boolean polyhedronContains(List<Face> faces, double dx, double dy, double dz,
            double radius) {
        for (Face face : faces) {
            if (face.nx * dx + face.ny * dy + face.nz * dz > face.d * radius + 1e-9) {
                return false;
            }
        }
        return true;
    }

    /** Icosahedron vertices, normalized to unit length. */
    private static double[][] icosaVertices() {
        double phi = (1.0 + Math.sqrt(5.0)) / 2.0;
        double[][] raw = {
                {0, 1, phi}, {0, -1, phi}, {0, 1, -phi}, {0, -1, -phi},
                {1, phi, 0}, {-1, phi, 0}, {1, -phi, 0}, {-1, -phi, 0},
                {phi, 0, 1}, {-phi, 0, 1}, {phi, 0, -1}, {-phi, 0, -1}};
        double[][] vertices = new double[12][];
        for (int i = 0; i < raw.length; i++) {
            double len = Math.sqrt(raw[i][0] * raw[i][0] + raw[i][1] * raw[i][1]
                    + raw[i][2] * raw[i][2]);
            vertices[i] = new double[]{raw[i][0] / len, raw[i][1] / len, raw[i][2] / len};
        }
        return vertices;
    }

    /** Icosahedron faces: every vertex triple whose plane has all others on one side. */
    private static List<Face> buildIcosaFaces() {
        double[][] vertices = icosaVertices();
        List<Face> faces = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            for (int j = i + 1; j < 12; j++) {
                for (int k = j + 1; k < 12; k++) {
                    double[] a = vertices[i];
                    double[] b = vertices[j];
                    double[] c = vertices[k];
                    double ux = b[0] - a[0];
                    double uy = b[1] - a[1];
                    double uz = b[2] - a[2];
                    double vx = c[0] - a[0];
                    double vy = c[1] - a[1];
                    double vz = c[2] - a[2];
                    double nx = uy * vz - uz * vy;
                    double ny = uz * vx - ux * vz;
                    double nz = ux * vy - uy * vx;
                    double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (len < 1e-12) {
                        continue;
                    }
                    nx /= len;
                    ny /= len;
                    nz /= len;
                    double d = nx * a[0] + ny * a[1] + nz * a[2];
                    if (d < 0) {
                        nx = -nx;
                        ny = -ny;
                        nz = -nz;
                        d = -d;
                    }
                    boolean face = true;
                    for (int m = 0; m < 12; m++) {
                        if (m == i || m == j || m == k) {
                            continue;
                        }
                        double[] v = vertices[m];
                        if (nx * v[0] + ny * v[1] + nz * v[2] > d + 1e-9) {
                            face = false;
                            break;
                        }
                    }
                    if (face) {
                        faces.add(new Face(nx, ny, nz, d));
                    }
                }
            }
        }
        return List.copyOf(faces);
    }

    /** Dodecahedron faces: dual of the icosahedron — one face per vertex direction. */
    private static List<Face> buildDodecaFaces() {
        double phi = (1.0 + Math.sqrt(5.0)) / 2.0;
        double invPhi = 1.0 / phi;
        double[][] raw = new double[20][];
        int idx = 0;
        for (int sx : new int[]{-1, 1}) {
            for (int sy : new int[]{-1, 1}) {
                for (int sz : new int[]{-1, 1}) {
                    raw[idx++] = new double[]{sx, sy, sz};
                }
            }
        }
        for (int s1 : new int[]{-1, 1}) {
            for (int s2 : new int[]{-1, 1}) {
                raw[idx++] = new double[]{0, s1 * phi, s2 * invPhi};
                raw[idx++] = new double[]{s1 * invPhi, 0, s2 * phi};
                raw[idx++] = new double[]{s1 * phi, s2 * invPhi, 0};
            }
        }
        double[][] vertices = new double[20][];
        for (int i = 0; i < raw.length; i++) {
            double len = Math.sqrt(raw[i][0] * raw[i][0] + raw[i][1] * raw[i][1]
                    + raw[i][2] * raw[i][2]);
            vertices[i] = new double[]{raw[i][0] / len, raw[i][1] / len, raw[i][2] / len};
        }
        List<Face> faces = new ArrayList<>();
        for (double[] direction : icosaVertices()) {
            double d = Double.NEGATIVE_INFINITY;
            for (double[] v : vertices) {
                d = Math.max(d, direction[0] * v[0] + direction[1] * v[1] + direction[2] * v[2]);
            }
            faces.add(new Face(direction[0], direction[1], direction[2], d));
        }
        return List.copyOf(faces);
    }
}
