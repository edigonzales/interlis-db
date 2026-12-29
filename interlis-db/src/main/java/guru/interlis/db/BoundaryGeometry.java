package guru.interlis.db;

import guru.interlis.transfer.TransferGeometry;
import guru.interlis.transfer.TransferGeometry.*;
import guru.interlis.validation.GeometryEngine;
import guru.interlis.validation.jts.JtsGeometryEngine;

import java.math.BigDecimal;
import java.util.*;

/**
 * Make exact point contacts explicit for topology checks only. This never changes the
 * event handed to the database or XTF writer. Crossings and disconnected interiors
 * still go through the normal geometry engine.
 */
final class BoundaryGeometry implements GeometryEngine {
    private final GeometryEngine engine = JtsGeometryEngine.standard();

    @Override public Check checkValue(Input input, Control control) {
        return engine.checkValue(noded(input, control.visit()), control);
    }

    @Override public Check checkCoverage(Source source, CoveragePurpose purpose, Control control) {
        return engine.checkCoverage(new Source() {
            @Override public boolean complete() { return source.complete(); }
            @Override public boolean reportLocalFindings() { return source.reportLocalFindings(); }
            @Override public Cursor open() {
                var cursor = source.open();
                return new Cursor() {
                    @Override public Optional<Input> next() {
                        return cursor.next().map(input -> noded(input, control.visit()));
                    }
                    @Override public void close() { cursor.close(); }
                };
            }
        }, purpose, control);
    }

    @Override public Measurement measure(Measure operation, Input input, Control control) {
        return engine.measure(operation, input, control);
    }
    @Override public Optional<SurfaceIndex> prepareSurfaces(List<Input> inputs, Runnable checkpoint) {
        return engine.prepareSurfaces(noded(inputs, checkpoint), checkpoint);
    }
    @Override public Optional<LineIndex> prepareLines(List<Input> inputs, Runnable checkpoint) {
        return engine.prepareLines(inputs, checkpoint);
    }
    @Override public Optional<SurfaceUnion> prepareSurfaceUnion(List<Input> inputs, Runnable checkpoint) {
        return engine.prepareSurfaceUnion(noded(inputs, checkpoint), checkpoint);
    }
    @Override public Optional<SurfaceCandidates> surfaceCandidates() { return engine.surfaceCandidates(); }

    private static List<Input> noded(List<Input> inputs, Runnable checkpoint) {
        return inputs.stream().map(input -> noded(input, checkpoint)).toList();
    }

    private static Input noded(Input input, Runnable visit) {
        TransferGeometry geometry = switch (input.value()) {
            case Surface s -> s.holes().isEmpty() ? s : node(List.of(s), visit).getFirst();
            case MultiSurface m -> new MultiSurface(node(m.surfaces(), visit));
            default -> input.value();
        };
        return geometry == input.value() ? input : new Input(geometry, input.type(), input.location(),
                input.language(), input.quantum(), input.overlap(), input.partial(), input.coordinateDomain(),
                input.overlapTrackQuantum(), input.xtfAreaEncoding());
    }

    private record Vertex(Ring ring, Coordinate point) { }

    private static List<Surface> node(List<Surface> surfaces, Runnable visit) {
        var vertices = new TreeMap<BigDecimal, List<Vertex>>();
        for (var surface : surfaces) {
            index(vertices, surface.shell(), visit);
            for (var hole : surface.holes()) index(vertices, hole, visit);
        }
        return surfaces.stream().map(s -> new Surface(node(s.shell(), vertices, visit),
                s.holes().stream().map(h -> node(h, vertices, visit)).toList())).toList();
    }

    private static void index(Map<BigDecimal, List<Vertex>> vertices, Ring ring, Runnable visit) {
        for (var line : ring.lines()) for (var part : line.parts()) {
            for (var segment : part.segments()) {
                visit.run();
                var point = segment.end();
                vertices.computeIfAbsent(axis(point, 0), ignored -> new ArrayList<>()).add(new Vertex(ring, point));
            }
        }
    }

    private static Ring node(Ring ring, NavigableMap<BigDecimal, List<Vertex>> vertices, Runnable visit) {
        return new Ring(ring.lines().stream().map(line -> new Polyline(line.parts().stream()
                .map(part -> split(ring, part, vertices, visit)).toList(), line.lineAttributes())).toList());
    }

    private static CurvePart split(Ring ring, CurvePart part, NavigableMap<BigDecimal, List<Vertex>> vertices, Runnable visit) {
        var segments = new ArrayList<Segment>();
        var start = part.start();
        for (var segment : part.segments()) {
            visit.run();
            var end = segment.end();
            if (segment instanceof Straight) {
                var x = axis(start, 0);
                var endX = axis(end, 0);
                int along = x.compareTo(endX) == 0 ? 1 : 0;
                var from = axis(start, along);
                var to = axis(end, along);
                NavigableMap<BigDecimal, Coordinate> contacts = new TreeMap<>();
                for (var points : vertices.subMap(x.min(endX), true, x.max(endX), true).values()) {
                    for (var vertex : points) {
                        visit.run();
                        if (vertex.ring() == ring) continue;
                        var point = vertex.point();
                        var at = axis(point, along);
                        if (at.compareTo(from.min(to)) <= 0 || at.compareTo(from.max(to)) >= 0) continue;
                        if (onLine(start, end, point, to.subtract(from), at.subtract(from))) contacts.put(at, point);
                    }
                }
                if (from.compareTo(to) > 0) contacts = contacts.descendingMap();
                contacts.values().forEach(point -> segments.add(new Straight(point)));
            }
            segments.add(segment);
            start = end;
        }
        return new CurvePart(part.start(), segments);
    }

    private static boolean onLine(Coordinate a, Coordinate b, Coordinate p, BigDecimal length, BigDecimal offset) {
        if (p.ordinates().size() != a.ordinates().size() || b.ordinates().size() != a.ordinates().size()) return false;
        for (int i = 0; i < a.ordinates().size(); i++) {
            var origin = axis(a, i);
            if (axis(p, i).subtract(origin).multiply(length)
                    .compareTo(axis(b, i).subtract(origin).multiply(offset)) != 0) return false;
        }
        return true;
    }

    private static BigDecimal axis(Coordinate point, int axis) { return point.ordinates().get(axis).exactValue(); }
}
