/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.config

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 发送统计：独立于配置，记在 QQ 目录下的 `stats.json`。
 *
 * 统计是观测数据不是设置项，所以不塞进 [KuchiguseConfig]（导入/重置配置会把它一起清掉）：
 * 单独一个文件，QQ 进程和设置页都在 QQ 进程里读写同一份。
 *
 * 记的是「今天 / 近7天 / 近30天 / 总历史」四个窗口各自的消息条数、加的前缀数、加的后缀数、
 * 替换命中数；外加近 30 天按日的日历（每日计数画粉色深浅）；以及今日/近7日的**时段分布**
 * 和近7日**每日时段频率图**（7 天 × 24 小时的格子）。
 */
object StatisticsStore {

    private const val TAG = "KuchiguseStats"
    private const val DIR_NAME = "qqkuchiguse"
    private const val FILE_NAME = "stats.json"

    private const val KEY_TODAY = "today"
    private const val KEY_WEEK = "week"
    private const val KEY_MONTH = "month"
    private const val KEY_TOTAL = "total"
    private const val KEY_BY_DAY = "byDay"
    private const val KEY_TODAY_BY_HOUR = "todayByHour"
    private const val KEY_WEEK_BY_HOUR = "weekByHour"
    private const val KEY_WEEK_DAILY = "weekDaily"
    private const val HOURS = 24

    /** 合并写盘的延迟：这段时间内的多条统计一次落盘。 */
    private const val FLUSH_DELAY_MS = 2_000L

    /** 日历最多画近 30 天，更早的日子留着只是让写盘文件变大。 */
    private const val BY_DAY_KEEP = 35

    /** 近 7 日频率图只需要 7 天，留一点余量给跨时区/补算。 */
    private const val WEEK_DAILY_KEEP = 10

    /** 日期/小时格式化器。SimpleDateFormat 构造很贵，ThreadLocal 每条线程留一份。 */
    private val DAY_FORMAT = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd", Locale.ROOT) }
    private val HOUR_OF_DAY_FORMAT = ThreadLocal.withInitial { SimpleDateFormat("H", Locale.ROOT) }

    /** 四个窗口各自的计数器。 */
    data class Counts(
        val messages: Long = 0,
        val prefixes: Long = 0,
        val suffixes: Long = 0,
        val replacements: Long = 0,
    )

    /** 一条统计快照：四个窗口 + 日历 + 时段分布 + 每日频率图。 */
    data class Snapshot(
        val today: Counts,
        val week: Counts,
        val month: Counts,
        val total: Counts,
        /** 近 30 天每日消息条数，键是 yyyy-MM-dd，只含非零的日期。 */
        val byDay: Map<String, Long>,
        /** 今日 0..23 各时段的消息条数。 */
        val todayByHour: LongArray,
        /** 近 7 日 0..23 各时段的消息条数。 */
        val weekByHour: LongArray,
        /** 近 7 日每日各时段消息条数：key yyyy-MM-dd → 24 桶。 */
        val weekDaily: Map<String, LongArray>,
    ) {
        /** 近 30 天日历，按日期从近到远。 */
        val dayList: List<Pair<String, Long>>
            get() = byDay.entries.sortedByDescending { it.key }.map { it.key to it.value }

        /** 近 7 天每日频率图的行（日期从旧到新），每行 24 桶。 */
        val weekDailyRows: List<Pair<String, LongArray>>
            get() = weekDaily.entries.sortedBy { it.key }.map { it.key to it.value }

        fun maxDaily(): Long = byDay.values.maxOrNull() ?: 0L
    }

    @Volatile
    private var cached: Snapshot? = null
    @Volatile
    private var dirty = false
    @Volatile
    private var flushScheduled = false
    private val flushLock = Any()
    @Volatile
    private var flushHandler: android.os.Handler? = null

    /** 冷启动时统计还没进内存，这段期间攒下的计数，落盘前补进快照。 */
    private var pending = Counts()
    private var pendingByDay: Map<String, Long> = emptyMap()
    private var pendingWeekly: Map<String, LongArray> = emptyMap()
    private val pendingLock = Any()

    private fun file(ctx: Context): File? {
        val root = ctx.getExternalFilesDir(null) ?: return null
        return File(File(root, DIR_NAME), FILE_NAME)
    }

    /**
     * 记录一条消息的处理结果。失败静默（不打断消息发送）。
     *
     * 只改内存里的 [cached]，写盘合并到 [flushScheduled] 之后：原先每条消息都要读盘 + 解析
     * 整份 JSON + 序列化 + 写临时文件再 rename，全在 QQ 发送线程上做；消息一多就是纯负债。
     * 现在每条消息只做几次算术，2 秒内的多条合并成一次写。
     *
     * 冷启动时 [cached] 还没填：这时不追着读盘，先把这次计数挂在 [pending] 上，
     * 真正落盘之前再读一次旧数据并补上。发送线程永远不碰文件。
     */
    fun record(ctx: Context, cfg: KuchiguseConfig, messages: Int, prefixes: Int, suffixes: Int, replacements: Int) {
        try {
            val now = System.currentTimeMillis()
            val today = dayKey(now)
            val cur = cached
            if (cur == null) {
                // 冷启动：计数、日历、时段图都先攒着，落盘前读一次旧数据再一起补上。
                kotlin.synchronized(pendingLock) {
                    pending = bump(pending, messages, prefixes, suffixes, replacements)
                    pendingByDay = addToDay(pendingByDay, today, messages)
                    if (cfg.statsHourlyEnabled) {
                        pendingWeekly = addHourly(pendingWeekly, today, hourOfDay(now), messages)
                    }
                }
                dirty = true
                scheduleFlush(ctx)
                return
            }
            val hour = hourOfDay(now)
            val newByDay = addToDay(cur.byDay, today, messages)
            val newWeekDaily = if (cfg.statsHourlyEnabled) {
                addHourly(cur.weekDaily, today, hour, messages)
            } else {
                cur.weekDaily
            }
            val updated = cur.copy(
                today = bump(cur.today, messages, prefixes, suffixes, replacements),
                week = bump(cur.week, messages, prefixes, suffixes, replacements),
                month = bump(cur.month, messages, prefixes, suffixes, replacements),
                total = bump(cur.total, messages, prefixes, suffixes, replacements),
                byDay = newByDay,
                // 时段频率统计关闭时不更新任何 hourly 数据。
                todayByHour = if (cfg.statsHourlyEnabled) addToHour(cur.todayByHour, hour, messages) else cur.todayByHour,
                weekByHour = if (cfg.statsHourlyEnabled) addToHour(cur.weekByHour, hour, messages) else cur.weekByHour,
                weekDaily = newWeekDaily,
            )
            cached = updated
            dirty = true
            scheduleFlush(ctx)
        } catch (t: Throwable) {
            Log.w(TAG, "record failed", t)
        }
    }

    /**
     * 合并写盘：用主线程 Handler 延迟触发，避免在发送线程上做文件 IO。
     *
     * 没有 Looper 的线程（极少见）就退回同步写，保证数据不丢。
     */
    private fun scheduleFlush(ctx: Context) {
        val looper = android.os.Looper.getMainLooper()
        if (looper == null) {
            flushNow(ctx)
            return
        }
        synchronized(flushLock) {
            if (flushScheduled) return
            flushScheduled = true
        }
        // Handler 复用一份：每次 new 一个再 post 出去，等于每条消息两秒就丢一个对象。
        val handler = flushHandler ?: android.os.Handler(looper).also { flushHandler = it }
        val target = ctx.applicationContext ?: ctx
        handler.postDelayed({
            synchronized(flushLock) { flushScheduled = false }
            flushNow(target)
        }, FLUSH_DELAY_MS)
    }

    /** 把内存里的统计立刻落盘。进程退后台、设置页销毁时也可以直接调。 */
    fun flushNow(ctx: Context) {
        if (!dirty) return
        val f = file(ctx) ?: return
        try {
            // 冷启动期间攒下的计数：读一次旧数据把攒的那些补上再写。
            val carried = kotlin.synchronized(pendingLock) {
                val p = pending
                val d = pendingByDay
                val w = pendingWeekly
                pending = Counts()
                pendingByDay = emptyMap()
                pendingWeekly = emptyMap()
                Triple(p, d, w)
            }
            var snap = cached ?: parse(read(f)) ?: emptySnapshot()
            val carriedCounts = carried.first
            if (carriedCounts.messages != 0L || carriedCounts.prefixes != 0L ||
                carriedCounts.suffixes != 0L || carriedCounts.replacements != 0L
            ) {
                val m = carriedCounts.messages.toInt()
                val p2 = carriedCounts.prefixes.toInt()
                val s2 = carriedCounts.suffixes.toInt()
                val r2 = carriedCounts.replacements.toInt()
                snap = snap.copy(
                    today = bump(snap.today, m, p2, s2, r2),
                    week = bump(snap.week, m, p2, s2, r2),
                    month = bump(snap.month, m, p2, s2, r2),
                    total = bump(snap.total, m, p2, s2, r2),
                )
            }
            // 冷启动攒下的日历和时段图按天合并进来。
            if (carried.second.isNotEmpty()) {
                val merged = java.util.TreeMap(snap.byDay)
                carried.second.forEach { (day, v) -> merged[day] = (merged[day] ?: 0L) + v }
                snap = snap.copy(byDay = merged)
            }
            if (carried.third.isNotEmpty()) {
                val merged = java.util.TreeMap(snap.weekDaily)
                carried.third.forEach { (day, arr) ->
                    val cur = merged[day] ?: LongArray(HOURS)
                    for (i in 0 until HOURS) cur[i] = cur[i] + arr[i]
                    merged[day] = cur
                }
                snap = snap.copy(weekDaily = merged)
            }
            write(f, snap)
            cached = snap
            dirty = false
        } catch (t: Throwable) {
            Log.w(TAG, "flush failed", t)
        }
    }

    private fun hourOfDay(t: Long): Int = HOUR_OF_DAY_FORMAT.get()!!.format(Date(t)).toInt()

    private fun emptySnapshot() = Snapshot(
        Counts(), Counts(), Counts(), Counts(), emptyMap(), LongArray(HOURS), LongArray(HOURS), emptyMap(),
    )

    /**
     * 清空所有统计。
     *
     * 直接删文件，同时把内存里还没落盘的计数丢掉；否则合并写盘会把刚清掉的数据又写回去。
     */
    @Synchronized
    fun clear(ctx: Context) {
        try {
            kotlin.synchronized(pendingLock) {
                pending = Counts()
                pendingByDay = emptyMap()
                pendingWeekly = emptyMap()
            }
            dirty = false
            cached = emptySnapshot()
            file(ctx)?.let { f ->
                if (f.exists()) f.delete()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "clear failed", t)
        }
    }

    /**
     * 当前统计。有缓存直接用；没有就重读盘并填上。
     *
     * 填缓存是必须的：[record] 靠「[cached] 为空」来判定冷启动，这里不填的话，
     * 用户先打开统计页、再发消息，那几条就会走 pending 分支被重复计一遍。
     * 设置页每切一次 Tab 都会问一遍，命中缓存后就是纯内存读。
     */
    fun snapshot(ctx: Context): Snapshot {
        cached?.let { return it }
        val loaded = parse(read(file(ctx))) ?: emptySnapshot()
        cached = loaded
        return loaded
    }

    private fun addToHour(arr: LongArray, hour: Int, n: Int): LongArray {
        val copy = arr.copyOf()
        copy[hour] = copy[hour] + n
        return copy
    }

    /**
     * 天的计数加一。
     *
     * 原先每次都 `byDay + (today to x)`：整张 Map 复制一遍。日期只增不减，用久了这张表会越拉越长，
     * 每条消息都在为一张越来越大的表做复制和写盘。这里改成可变 Map 就地改，超期才裁剪：
     * 日历只画近 30 天，更早的留着没有用处。
     */
    private fun addToDay(byDay: Map<String, Long>, day: String, n: Int): Map<String, Long> {
        val m = java.util.TreeMap(byDay)
        m[day] = (m[day] ?: 0L) + n
        while (m.size > BY_DAY_KEEP) {
            val oldest = m.firstKey()
            if (oldest == day) break
            m.remove(oldest)
        }
        return m
    }

    /** 近 7 日频率图：只留最近 7 天，超出裁掉，规则同上。 */
    private fun addHourly(
        weekDaily: Map<String, LongArray>, day: String, hour: Int, n: Int,
    ): Map<String, LongArray> {
        val m = java.util.TreeMap(weekDaily)
        m[day] = addToHour(m[day] ?: LongArray(HOURS), hour, n)
        while (m.size > WEEK_DAILY_KEEP) {
            val oldest = m.firstKey()
            if (oldest == day) break
            m.remove(oldest)
        }
        return m
    }

    private fun bump(
        base: Counts,
        messages: Int,
        prefixes: Int,
        suffixes: Int,
        replacements: Int,
    ): Counts = base.copy(
        messages = base.messages + messages,
        prefixes = base.prefixes + prefixes,
        suffixes = base.suffixes + suffixes,
        replacements = base.replacements + replacements,
    )

    private fun dayKey(t: Long): String = DAY_FORMAT.get()!!.format(Date(t))

    private fun read(f: File?): String? = try {
        f?.takeIf { it.exists() }?.readText()
    } catch (t: Throwable) {
        Log.w(TAG, "read failed", t)
        null
    }

    private fun parse(text: String?): Snapshot? {
        if (text.isNullOrBlank()) return null
        return try {
            val o = JSONObject(text)
            fun counts(key: String): Counts {
                val c = o.optJSONObject(key) ?: return Counts()
                return Counts(
                    messages = c.optLong("messages", 0),
                    prefixes = c.optLong("prefixes", 0),
                    suffixes = c.optLong("suffixes", 0),
                    replacements = c.optLong("replacements", 0),
                )
            }
            fun hourArr(key: String): LongArray {
                val a = o.optJSONArray(key) ?: return LongArray(HOURS)
                val out = LongArray(HOURS)
                for (i in 0 until minOf(a.length(), HOURS)) out[i] = a.optLong(i, 0)
                return out
            }
            val byDay = mutableMapOf<String, Long>()
            o.optJSONObject(KEY_BY_DAY)?.keys()?.forEach { k ->
                byDay[k] = o.optJSONObject(KEY_BY_DAY)?.optLong(k, 0) ?: 0L
            }
            val weekDaily = mutableMapOf<String, LongArray>()
            o.optJSONObject(KEY_WEEK_DAILY)?.keys()?.forEach { k ->
                weekDaily[k] = hourArrOf(o.optJSONObject(KEY_WEEK_DAILY)?.optJSONArray(k))
            }
            Snapshot(
                counts(KEY_TODAY),
                counts(KEY_WEEK),
                counts(KEY_MONTH),
                counts(KEY_TOTAL),
                byDay,
                hourArr(KEY_TODAY_BY_HOUR),
                hourArr(KEY_WEEK_BY_HOUR),
                weekDaily,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "parse failed", t)
            null
        }
    }

    private fun hourArrOf(a: org.json.JSONArray?): LongArray {
        if (a == null) return LongArray(HOURS)
        val out = LongArray(HOURS)
        for (i in 0 until minOf(a.length(), HOURS)) out[i] = a.optLong(i, 0)
        return out
    }

    private fun write(f: File, s: Snapshot) {
        f.parentFile?.mkdirs()
        val obj = JSONObject()
            .put(KEY_TODAY, countsJson(s.today))
            .put(KEY_WEEK, countsJson(s.week))
            .put(KEY_MONTH, countsJson(s.month))
            .put(KEY_TOTAL, countsJson(s.total))
        val byDay = JSONObject()
        s.byDay.entries.sortedBy { it.key }.forEach { (k, v) -> byDay.put(k, v) }
        obj.put(KEY_BY_DAY, byDay)
        obj.put(KEY_TODAY_BY_HOUR, longArrJson(s.todayByHour))
        obj.put(KEY_WEEK_BY_HOUR, longArrJson(s.weekByHour))
        val weekDaily = JSONObject()
        s.weekDaily.entries.sortedBy { it.key }.forEach { (k, v) -> weekDaily.put(k, longArrJson(v)) }
        obj.put(KEY_WEEK_DAILY, weekDaily)
        val tmp = File(f.parentFile, "${f.name}.tmp")
        tmp.writeText(obj.toString())
        if (!tmp.renameTo(f)) {
            f.writeText(obj.toString())
            tmp.delete()
        }
    }

    private fun longArrJson(arr: LongArray): org.json.JSONArray =
        org.json.JSONArray().apply { arr.forEach { put(it) } }

    private fun countsJson(c: Counts): JSONObject = JSONObject()
        .put("messages", c.messages)
        .put("prefixes", c.prefixes)
        .put("suffixes", c.suffixes)
        .put("replacements", c.replacements)
}
