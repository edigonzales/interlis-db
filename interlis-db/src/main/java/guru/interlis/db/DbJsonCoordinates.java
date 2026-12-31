package guru.interlis.db;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import guru.interlis.model.CardinalityUpper;
import guru.interlis.model.CollectionKind;
import guru.interlis.model.CollectionType;
import guru.interlis.model.CoordinateType;
import guru.interlis.transfer.AttributeSlot;
import guru.interlis.transfer.TransferGeometry.Coordinate;
import guru.interlis.transfer.TransferGeometry.MultiCoordinate;
import guru.interlis.transfer.TransferValue;
import guru.interlis.transfer.TransferValue.NumberValue;
import guru.interlis.transfer.TransferValue.Repeated;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbJsonValue.requireToken;

/** ili2db stores one optional geometry as an object, irrespective of LIST or BAG. */
record DbJsonCoordinates(CollectionKind kind, int dimensions, boolean multi) implements DbJsonValue {
    static DbJsonCoordinates describe(CollectionType collection, CoordinateType type, AttributeSlot field) {
        if (!CardinalityUpper.finite(1).equals(collection.cardinality().upper()) || !DbMapping.storageDimensions(type)) {
            throw DbMapping.unsupported("JSON coordinate collection at " + field.name().declared());
        }
        return new DbJsonCoordinates(collection.collectionKind(), type.dimensions(), type.multiCoordinate());
    }

    @Override
    public TransferValue read(JsonReader reader) throws IOException {
        if (!multi) return new Repeated(kind, List.of(point(reader)));
        var points = new ArrayList<Coordinate>();
        boolean typed = false, supplied = false;
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (name.equals("@type") && !typed) {
                requireType(reader, "MULTICOORD");
                typed = true;
            } else if (name.equals("coord") && !supplied) {
                supplied = true;
                reader.beginArray();
                while (reader.hasNext()) {
                    checkCount(points.size() + 1);
                    points.add(point(reader));
                }
                reader.endArray();
            } else throw new DbException("Invalid MULTICOORD member " + name);
        }
        reader.endObject();
        if (!typed || !supplied || points.isEmpty()) throw new DbException("Incomplete MULTICOORD");
        return new Repeated(kind, List.of(new MultiCoordinate(points)));
    }

    private static void requireType(JsonReader reader, String type) throws IOException {
        requireToken(reader, JsonToken.STRING);
        if (!type.equals(reader.nextString())) throw new DbException("Expected " + type);
    }

    private Coordinate point(JsonReader reader) throws IOException {
        var axes = new NumberValue[dimensions];
        boolean typed = false;
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (name.equals("@type") && !typed) {
                requireType(reader, "COORD");
                typed = true;
                continue;
            }
            int index = switch (name) { case "C1" -> 0; case "C2" -> 1; case "C3" -> 2; default -> -1; };
            if (index < 0 || index >= dimensions || axes[index] != null) throw new DbException("Invalid COORD member " + name);
            requireToken(reader, JsonToken.NUMBER);
            String text = reader.nextString();
            try {
                axes[index] = new NumberValue(text, new BigDecimal(text));
            } catch (NumberFormatException failure) {
                throw new DbException("Invalid ordinate " + name, failure);
            }
        }
        reader.endObject();
        if (!typed || java.util.Arrays.asList(axes).contains(null)) throw new DbException("Incomplete COORD");
        return new Coordinate(List.of(axes));
    }

    @Override
    public void write(JsonWriter writer, TransferValue value) throws IOException {
        if (!(value instanceof Repeated repeated) || repeated.kind() != kind || repeated.values().size() != 1) {
            throw new DbException("Expected exactly one JSON geometry");
        }
        var item = repeated.values().getFirst();
        if (multi && item instanceof MultiCoordinate points) {
            checkCount(points.coordinates().size());
            writer.beginObject().name("@type").value("MULTICOORD").name("coord").beginArray();
            for (var point : points.coordinates()) writePoint(writer, point);
            writer.endArray().endObject();
        } else if (!multi && item instanceof Coordinate point) {
            writePoint(writer, point);
        } else throw new DbException("Unexpected JSON geometry type");
    }

    private static void checkCount(int size) {
        if (size == 0 || size > GeometryBinary.MAX_VERTICES) throw new DbException("Invalid MULTICOORD size " + size);
    }

    private void writePoint(JsonWriter writer, Coordinate point) throws IOException {
        if (point.ordinates().size() != dimensions) throw new DbException("Wrong COORD dimension");
        writer.beginObject().name("@type").value("COORD");
        for (int i = 0; i < dimensions; i++) writer.name("C" + (i + 1)).value(point.ordinates().get(i).exactValue());
        writer.endObject();
    }
}
