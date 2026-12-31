"""Read each successful FileGDB replay independently with GDAL's OpenFileGDB driver."""
from collections import Counter
import csv
from pathlib import Path
import sys
from osgeo import gdal, ogr

gdal.UseExceptions()
ogr.UseExceptions()


def inspect(path):
    counts = Counter()
    with gdal.OpenEx(str(path), gdal.OF_VECTOR | gdal.OF_READONLY, allowed_drivers=['OpenFileGDB']) as dataset:
        for layer in dataset:
            counts['Tables'] += 1
            if layer.GetGeomType() != ogr.wkbNone:
                counts['FeatureClasses'] += 1
            expected = layer.GetFeatureCount()
            seen = 0
            layer.ResetReading()
            for feature in layer:
                seen += 1
                counts['Rows'] += 1
                geometry = feature.GetGeometryRef()
                if geometry is not None:
                    if not geometry.ExportToIsoWkb():
                        raise ValueError(f'{path}/{layer.GetName()} FID {feature.GetFID()} has no WKB')
                    counts['Geometries'] += 1
            if seen != expected:
                raise ValueError(f'{path}/{layer.GetName()} expected {expected}, found {seen}')
    if not counts['Tables']:
        raise ValueError(f'No user tables in {path}')
    return counts


def verify(work):
    columns = ['Tables', 'FeatureClasses', 'Rows', 'Geometries']
    totals = Counter()
    with (work / 'matrix.csv').open(encoding='utf-8') as source, (work / 'gdal.csv').open(
            'w', newline='', encoding='utf-8') as output:
        writer = csv.writer(output, lineterminator='\n')
        writer.writerow(['Case', *columns])
        for job in csv.DictReader(source):
            if job['FileGDB'] != 'OK':
                continue
            values = inspect(work / job['Case'] / 'filegdb' / 'test.gdb')
            totals.update(values)
            totals['Databases'] += 1
            writer.writerow([job['Case'], *(values[key] for key in columns)])
    if totals['Databases'] != 293:
        raise ValueError('Unexpected count of successful FileGDB jobs')
    print(gdal.VersionInfo('RELEASE_NAME'), dict(totals))


if __name__ == '__main__':
    verify(Path(sys.argv[1]))
