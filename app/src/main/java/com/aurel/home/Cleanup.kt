package com.aurel.home

/** Deletes what was watched ([CleanupCore]), as the settings say; never a file of Aurel Server. */
class Cleanup(private val engine: MediaEngine, private val cfg: Config, private val accounts: ServerAccounts) {
    /** What would be deleted now with these periods. */
    fun plan(movieDays: Int = cfg.cleanMovieDays, episodeDays: Int = cfg.cleanEpisodeDays, now: Long = System.currentTimeMillis()): List<CleanupCore.Doomed> {
        if (movieDays <= 0 && episodeDays <= 0) return emptyList()
        return due(movieDays, episodeDays, now, null)
    }

    private fun ahead(afterMs: Long) = if (!cfg.cleanAhead) null else engine.series.ahead().takeIf { it.isNotEmpty() }?.let { CleanupCore.Ahead(it, afterMs) }

    private fun due(movieDays: Int, episodeDays: Int, now: Long, ahead: CleanupCore.Ahead?) =
        CleanupCore.pick(engine.library.items(0), accounts.allWatch(), movieDays, episodeDays, now, ahead)
            .filter { runCatching { engine.library.requireOwn(it.item, it.season, it.episode) }.isSuccess }

    /**
     * Makes room for the next episode of a show that comes a few at a time: what was watched of such shows goes now, the one
     * finished longest ago first, until [enough] is true. The last minutes of an episode may still be playing: half an hour stays.
     */
    @Synchronized fun makeRoom(enough: () -> Boolean): List<String> {
        val files = due(0, 0, System.currentTimeMillis(), ahead(30 * 60_000L) ?: return emptyList()).groupBy { it.file }.values.sortedBy { f -> f.maxOf { it.last } }
        val gone = mutableListOf<String>()
        for (f in files) { if (enough()) break; gone += delete(f) }
        return gone
    }

    /** Deletes what is due; returns the names of what went. */
    @Synchronized fun run(): List<String> = delete(due(cfg.cleanMovieDays, cfg.cleanEpisodeDays, System.currentTimeMillis(), ahead(SeriesCore.DAY)))

    /** Everything watched that is here, and when it goes. */
    fun schedule(): List<CleanupCore.Fate> =
        CleanupCore.fates(engine.library.items(0), accounts.allWatch(), cfg.cleanMovieDays, cfg.cleanEpisodeDays, ahead(SeriesCore.DAY)).map { f ->
            if (runCatching { engine.library.requireOwn(f.item, f.season, f.episode) }.isSuccess) f else f.copy(at = null, keep = CleanupCore.Keep.OTHER_SERVER)
        }

    private fun delete(due: List<CleanupCore.Doomed>): List<String> {
        engine.harvest()
        // Nothing of it is to be fetched again, by its tracker or by a followed list: all are let go of before the first file goes.
        for (d in due) {
            val id = d.item.imdb ?: continue
            if (d.season == null) { if (!engine.movies.set(id, org.json.JSONObject().put("monitored", false))) engine.movies.keepOut(id) }
            else if (!engine.series.monitor(id, d.season, d.episode, false)) engine.series.keepOut(id)
        }
        return due.distinctBy { it.file }.mapNotNull { d ->
            val name = d.item.name + (d.season?.let { " " + episodeCode(it, d.episode ?: 0) } ?: "")
            runCatching { engine.library.delete(d.item, d.season, d.episode) }
                .onSuccess { engine.logDeleted(d.item, d.season, d.episode, it, "watched"); engine.organizer.log.add("Deleted watched $name (${DownloadsCore.sizeText(it)})") }
                .onFailure { engine.organizer.log.add("Could not delete watched $name: ${it.message}") }
                .map { name }.getOrNull()
        }
    }
}
