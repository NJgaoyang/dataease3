package io.dataease.visualization.manage;

import io.dataease.visualization.dao.ext.po.VisualizationResourcePO;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.BiFunction;

/** Merge ordered database pages without loading entire business tables into memory. */
final class WorkspacePageMerge {
    record Source(long total, BiFunction<Long, Integer, List<VisualizationResourcePO>> fetch) {}
    record Result(List<VisualizationResourcePO> rows, long total) {}

    private static final class Cursor {
        final Source source;
        final int window;
        long nextOffset;
        List<VisualizationResourcePO> rows = List.of();
        int position;

        Cursor(Source source, int window) {
            this.source = source;
            this.window = window;
        }

        boolean advance() {
            if (++position < rows.size()) return true;
            if (nextOffset >= source.total()) return false;
            rows = source.fetch().apply(nextOffset, window);
            nextOffset += rows.size();
            position = 0;
            return !rows.isEmpty();
        }

        VisualizationResourcePO current() {
            return rows.get(position);
        }
    }

    static Result page(List<Source> sources, long offset, int size, boolean ascending) {
        long total = sources.stream().mapToLong(Source::total).sum();
        if (offset >= total || sources.isEmpty()) return new Result(List.of(), total);
        if (sources.size() == 1) return new Result(sources.getFirst().fetch().apply(offset, size), total);
        Comparator<VisualizationResourcePO> comparator = Comparator.comparingLong(row ->
                row.getLastEditTime() == null ? 0L : row.getLastEditTime());
        if (!ascending) comparator = comparator.reversed();
        comparator = comparator.thenComparing(VisualizationResourcePO::getType)
                .thenComparing(VisualizationResourcePO::getResourceId);
        var queue = new PriorityQueue<Cursor>(Comparator.comparing(Cursor::current, comparator));
        for (Source source : sources) {
            var cursor = new Cursor(source, Math.max(size, 50));
            if (cursor.advance()) queue.add(cursor);
        }
        List<VisualizationResourcePO> result = new ArrayList<>(size);
        long skipped = 0;
        while (!queue.isEmpty() && result.size() < size) {
            Cursor cursor = queue.remove();
            if (skipped < offset) skipped++;
            else result.add(cursor.current());
            if (result.size() < size && cursor.advance()) queue.add(cursor);
        }
        return new Result(result, total);
    }
}
