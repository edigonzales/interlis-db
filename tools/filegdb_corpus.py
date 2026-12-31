"""Replay the fixed ili2db inputs on local starters. Keep IDs and compare failure diagnostics."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import csv
import os
from pathlib import Path
import subprocess
import sys
import zipfile

from compare_xtf import document
from qualify_ili2db import corpus, PROJECT, DOCS, BUILD, read

WORKERS = 4
RUNNER = PROJECT / 'interlis-db/src/dbInteropTest/java/guru/interlis/db/FileGdbCorpus.java'


def cases(work):
    audit = DOCS / 'audit-2026-12-28'
    models = {r['ILI']: r['Modell'] for r in read(audit / 'schema.csv')}
    for key, name in [('XTF', 'xtf'), ('ILI', 'schema')]:
        for i, row in enumerate(read(audit / (name + '.csv'))):
            data = row[key]
            optional = data.endswith(('Datatypes23Attr.xtf', 'MultiSurfaceArea24.xtf'))
            for profile in ('Standard', 'Profil'):
                for suffix in (['', '-off'] if optional else ['']):
                    label = f'{profile}-{name}-{i:03d}{suffix}'
                    args = [label, models[row['ILI']], str(work / row['ILI'])]
                    if key == 'XTF':
                        args.append(str(work / data))
                    yield label, data, '\t'.join(args)


def run(checkout, work):
    work.mkdir(mode=0o700, parents=True)
    corpus(checkout, work)
    with zipfile.ZipFile(BUILD / 'distributions/ili2filegdb-5.5.2.zip') as archive:
        archive.extractall(work)
    subprocess.run(['javac', '-cp', 'libs/*', '-d', '.', RUNNER], cwd=work, check=True)
    jobs = [item for _, _, item in cases(work)]

    def worker(i):
        request = work / f'jobs{i}.tsv'
        request.write_text('\n'.join(jobs[i::WORKERS]) + '\n', encoding='utf-8')
        with (work / f'worker{i}.log').open('w') as out:
            subprocess.run(['java', '-Duser.timezone=UTC', '-Xmx384m', '--enable-native-access=ALL-UNNAMED',
                            '-cp', os.pathsep.join(['.', 'libs/*']), 'guru.interlis.db.FileGdbCorpus',
                            request, work], cwd=work, check=True, stdout=out, stderr=out)

    with ThreadPoolExecutor(WORKERS) as pool:
        list(pool.map(worker, range(WORKERS)))


def outcome(directories, stages):
    if len(set(stages)) != 1:
        return 'different stage'
    if stages[0] == 'OK':
        exports = [document(d / 'result.xtf', ({}, {}, set())) for d in directories]
        return 'equal' if all(value == exports[0] for value in exports) else 'different XTF'
    logfile = {'schema': 'schemaimport.log', 'import': 'import.log', 'export': 'export.log'}[stages[0]]
    messages = {(d / logfile).read_bytes() for d in directories}
    return 'both rejected' if len(messages) == 1 else 'different diagnostic'


def compare(work, postgis):
    jobs = list(cases(work))
    if len(jobs) != 344 or len({label for label, _, _ in jobs}) != 344:
        raise ValueError('Unexpected qualification inventory')
    failed = 0
    result = 'matrix.csv' if postgis else 'comparison.csv'
    with (work / result).open('w', newline='', encoding='utf-8') as out:
        writer = csv.writer(out, lineterminator='\n')
        names = ['GeoPackage', 'FileGDB'] + (['PostGIS'] if postgis else [])
        writer.writerow(['Case', 'Input', *names, 'Result'])
        for label, data, _ in jobs:
            folder = work / label
            stages = (folder / 'status').read_text().split()
            directories = [folder / 'gpkg', folder / 'filegdb']
            if postgis:
                directories.append(work / 'postgis' / label)
                stages.append((directories[-1] / 'status').read_text().strip())
            if len(stages) != len(names):
                raise ValueError(f'Incomplete result for {label}')
            status = outcome(directories, stages)
            writer.writerow([label, data, *stages, status])
            if status.startswith('different'):
                print(label, data, *stages, status)
                failed += 1
    print(len(jobs), 'jobs,', failed, 'differences')
    return bool(failed)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--postgis', action='store_true', help='include a completed PostGIS replay')
    parser.add_argument('checkout', nargs='?', type=Path, help='local ili2db checkout for a new replay')
    parser.add_argument('work', type=Path)
    args = parser.parse_args()
    work = args.work.resolve()
    if args.postgis == (args.checkout is not None):
        parser.error('use either CHECKOUT WORK for a new run or --postgis WORK for comparison')
    if args.checkout:
        run(args.checkout.resolve(), work)
    return compare(work, args.postgis)


if __name__ == '__main__':
    sys.exit(main())
