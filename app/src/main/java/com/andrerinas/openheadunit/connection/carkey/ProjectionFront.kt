package com.andrerinas.openheadunit.connection.carkey

/** One visit of the projection to the front. It lasts until onStop or picture-in-picture, across reconnects. */
class ProjectionFront(val reclaim: (callEnd: Boolean) -> Unit) {
    /** Our app id was ours in this visit, so a player that has it later is the driver's choice. */
    @Volatile var keysMet = false
}
