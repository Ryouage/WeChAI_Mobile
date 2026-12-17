package com.wechatai.app.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * #18：联系人详情加载协调器（纯 JVM 可测）。
 * - 切换联系人时取消在途旧请求，仅允许最新 talker + generation 提交状态；
 * - 清空或重置数据时使旧代次失效，防止旧快照回写覆盖。
 */
internal class ContactDetailCoordinator<T : Any>(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val talkerOf: (T) -> String,
    private val loader: suspend (String) -> T,
) {
    private val _detail = MutableStateFlow<T?>(null)
    val detail: StateFlow<T?> = _detail.asStateFlow()

    private val lock = Any()
    private var generation = 0L
    private var activeTalker: String? = null
    private var activeJob: Job? = null

    fun load(talker: String) {
        val gen: Long
        val previousJob: Job?
        synchronized(lock) {
            gen = ++generation
            activeTalker = talker
            previousJob = activeJob
            if (_detail.value?.let(talkerOf) != talker) {
                _detail.value = null
            }
        }
        previousJob?.cancel()
        val job = scope.launch {
            val loaded = withContext(ioDispatcher) { loader(talker) }
            synchronized(lock) {
                if (gen == generation && activeTalker == talker) {
                    _detail.value = loaded
                }
            }
        }
        synchronized(lock) {
            if (gen == generation) {
                activeJob = job
            } else {
                job.cancel()
            }
        }
    }

    fun invalidate(talker: String? = null, clearState: Boolean = true) {
        val jobToCancel: Job?
        synchronized(lock) {
            if (talker != null && activeTalker != null && activeTalker != talker) return
            generation++
            jobToCancel = activeJob
            activeJob = null
            if (clearState) _detail.value = null
        }
        jobToCancel?.cancel()
    }
}
