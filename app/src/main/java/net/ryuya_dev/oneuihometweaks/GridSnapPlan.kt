package net.ryuya_dev.oneuihometweaks

import java.util.ArrayList
import java.util.Comparator
import java.util.HashSet
import java.util.LinkedHashMap
import java.util.function.ToIntFunction
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic

/** ウィジェットは動かさず、対象が重複なく収まるページだけにセルを割り当てる。 */
object GridSnapPlan {
    /** 移動中は大きいフォルダーを含む他のアイコンのセルをすべて確保する。 */
    @JvmStatic
    fun move(
        columns: Int,
        rows: Int,
        width: Int,
        height: Int,
        item: GridSnapPlan.Item,
        occupiedSlots: MutableCollection<GridSnapPlan.Slot?>,
    ): GridSnapPlan.Slot? = move(columns, rows, width, height, item, occupiedSlots, permitted = null)

    @JvmStatic
    fun move(
        columns: Int,
        rows: Int,
        width: Int,
        height: Int,
        item: Item,
        occupiedSlots: MutableCollection<Slot?>,
        permitted: ((Item, Slot) -> Boolean)?,
    ): GridSnapPlan.Slot? {
        if (
            columns < 1 ||
                rows < 1 ||
                columns > 20 ||
                rows > 20 ||
                width <= 0 ||
                height <= 0 ||
                item.spanX < 1 ||
                item.spanY < 1 ||
                item.spanX > columns ||
                item.spanY > rows
        )
            return null
        val occupied = Array<BooleanArray?>(rows) { BooleanArray(columns) }
        for (other in occupiedSlots) {
            if (other!!.source!!.id == item.id) continue
            if (!GridSnapPlan.free(occupied, other!!.column, other!!.row, other!!.source!!))
                return null
            GridSnapPlan.occupy(occupied, other!!)
        }
        return nearestFree(occupied, item, width, height, permitted)
    }

    @JvmStatic
    fun build(
        columns: Int,
        rows: Int,
        cellWidth: Int,
        cellHeight: Int,
        items: MutableList<GridSnapPlan.Item?>?,
        previous: MutableMap<Int?, GridSnapPlan.Slot?>,
    ): MutableMap<Int?, GridSnapPlan.Slot?>? =
        build(columns, rows, cellWidth, cellHeight, items, previous, permitted = null)

    @JvmStatic
    fun build(
        columns: Int,
        rows: Int,
        cellWidth: Int,
        cellHeight: Int,
        items: MutableList<Item?>?,
        previous: MutableMap<Int?, Slot?>,
        permitted: ((Item, Slot) -> Boolean)?,
    ): MutableMap<Int?, GridSnapPlan.Slot?>? {
        if (
            columns < 1 ||
                rows < 1 ||
                columns > 20 ||
                rows > 20 ||
                cellWidth <= 0 ||
                cellHeight <= 0
        )
            return null
        val occupied = Array<BooleanArray?>(rows) { BooleanArray(columns) }
        val result = LinkedHashMap<Int?, GridSnapPlan.Slot?>()
        val pending = ArrayList<GridSnapPlan.Item?>(items)
        val ids = HashSet<Int?>()
        for (item in pending) if (
            !ids.add(item!!.id) ||
                item!!.spanX < 1 ||
                item!!.spanY < 1 ||
                item!!.spanX > columns ||
                item!!.spanY > rows
        )
            return null
        pending.sortWith(Comparator.comparingInt<GridSnapPlan.Item?>(GridSnapPlan.Item::id))
        // ウィジェットの移動後も使えるセルに限り、変更のないアイコンの位置を維持する。
        val iterator = pending.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next()
            val old = previous.get(item!!.id)
            if (
                old != null &&
                    item == old.source &&
                    GridSnapPlan.free(occupied, old.column, old.row, item!!)
            ) {
                val slot = slot(item, old.column, old.row, cellWidth, cellHeight)
                if (permitted?.invoke(item, slot) == false) continue
                result[item.id] = slot
                occupy(occupied, slot)
                iterator.remove()
            }
        }
        // 大きいフォルダーを優先し、同じ面積なら識別子順に配置する。
        pending.sortWith(
            Comparator.comparingInt<GridSnapPlan.Item?>(
                    ToIntFunction { i: GridSnapPlan.Item? -> -(i!!.spanX * i!!.spanY) },
                )
                .thenComparingInt { item -> checkNotNull(item).id },
        )
        for (entry in pending) {
            val item = checkNotNull(entry)
            // 許可された空きがない場合だけ、このアイコンの投影可否を後段のガードに委ねる。
            val best = nearestFree(occupied, item, cellWidth, cellHeight, permitted, allowFallback = true)
                ?: return null
            result[item.id] = best
            occupy(occupied, best)
        }
        return result
    }

    private fun nearestFree(
        occupied: Array<BooleanArray?>,
        item: Item,
        width: Int,
        height: Int,
        permitted: ((Item, Slot) -> Boolean)?,
        allowFallback: Boolean = false,
    ): Slot? {
        var best: Slot? = null
        var distance = Double.POSITIVE_INFINITY
        var fallback: Slot? = null
        var fallbackDistance = Double.POSITIVE_INFINITY
        val columns = occupied[0]!!.size
        for (row in 0..occupied.size - item.spanY) for (column in 0..columns - item.spanX) {
            if (!free(occupied, column, row, item)) continue
            val candidate = slot(item, column, row, width, height)
            val dx = candidate.x.toDouble() - item.x
            val dy = candidate.y.toDouble() - item.y
            val next = dx * dx + dy * dy
            if (next >= distance) continue
            if (permitted?.invoke(item, candidate) != false) {
                best = candidate
                distance = next
            } else if (allowFallback && best == null && next < fallbackDistance) {
                fallback = candidate
                fallbackDistance = next
            }
        }
        return best ?: fallback
    }

    @JvmStatic
    private fun slot(
        item: GridSnapPlan.Item,
        column: Int,
        row: Int,
        width: Int,
        height: Int,
    ): GridSnapPlan.Slot {
        return GridSnapPlan.Slot(
            column,
            row,
            item.offsetX + column * width,
            item.offsetY + row * height,
            item,
        )
    }

    @JvmStatic
    private fun free(
        occupied: Array<BooleanArray?>,
        column: Int,
        row: Int,
        item: GridSnapPlan.Item,
    ): Boolean {
        if (
            column < 0 ||
                row < 0 ||
                row + item.spanY > occupied.size ||
                column + item.spanX > occupied[0]!!.size
        )
            return false
        for (y in row until row + item.spanY) for (x in column until column + item.spanX) if (
            occupied!![y]!![x]
        )
            return false
        return true
    }

    @JvmStatic
    private fun occupy(occupied: Array<BooleanArray?>, slot: GridSnapPlan.Slot) {
        for (y in slot.row until slot.row + slot.source!!.spanY) for (x in
            slot.column until slot.column + slot.source!!.spanX) occupied!![y]!![x] = true
    }

    @JvmRecord
    data class Item(
        val id: Int,
        val x: Int,
        val y: Int,
        val spanX: Int,
        val spanY: Int,
        val offsetX: Int,
        val offsetY: Int,
    ) {
        override fun toString(): String =
            "Item[id=$id, x=$x, y=$y, spanX=$spanX, spanY=$spanY, offsetX=$offsetX, offsetY=$offsetY]"
    }

    @JvmRecord
    data class Slot(
        val column: Int,
        val row: Int,
        val x: Int,
        val y: Int,
        val source: GridSnapPlan.Item?,
    ) {
        override fun toString(): String =
            "Slot[column=$column, row=$row, x=$x, y=$y, source=$source]"
    }
}
