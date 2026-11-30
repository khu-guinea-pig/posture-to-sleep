package com.example.posturetosleep.recording

import com.example.posturetosleep.data.local.EventDao
import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.SensorSampleDao
import com.example.posturetosleep.data.local.SensorSampleEntity

/** [SampleSink]의 Room 구현. 한 번에 받은 샘플은 한 트랜잭션으로 저장한다. */
class RoomSampleSink(private val dao: SensorSampleDao) : SampleSink {
    override suspend fun save(samples: List<SensorSampleEntity>) {
        dao.insertAll(samples)
    }
}

/** [EventSink]의 Room 구현. */
class RoomEventSink(private val dao: EventDao) : EventSink {
    override suspend fun save(event: EventEntity) {
        dao.insert(event)
    }
}
