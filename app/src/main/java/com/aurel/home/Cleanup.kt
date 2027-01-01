package com.aurel.home

/** Deletes what was watched ([CleanupCore]), as the settings say; never a file of Aurel Server. */
class Cleanup(private val engine: MediaEngine, private val cfg: Config, private val accounts: ServerAccounts) {
    /** What would be deleted now with these periods. */
    fun plan(movieDays: Int = cfg.cleanMovieDays, episodeDays: Int = cfg.cleanEpisodeDays, now: Long = System.currentTimeMillis()): List<CleanupCore.Doomed> {
        if (movieDays <= 0 && episodeDays <= 0) return emptyList()
        return CleanupCore.pick(engine.library.items(0), accounts.allWatch(), movieDays, episodeDays, now)
            .filter { runCatching { engine.library.requireOwn(it.item, it.season, it.episode) }.isSuccess }
    }

    /** Deletes what is due; returns the names of what went. */
    @Synchronized fun run(): List<String> {
        val due = plan()
        // Nothing of it is to be fetched again, by its tracker or by a followed list: all are let go of before the first file goes.
        for (d in due) {
            val id = d.item.imdb ?: continue
            if (d.season == null) { if (!engine.movies.set(id, org.json.JSONObject().put("monitored", false))) engine.movies.keepOut(id) }
            else if (!engine.series.monitor(id, d.season, d.episode, false)) engine.series.keepOut(id)
        }
        return due.distinctBy { it.file }.mapNotNull { d ->
            val name = d.item.name + (d.season?.let { " S%02dE%02d".format(it, d.episode) } ?: "")
            runCatching { engine.library.delete(d.item, d.season, d.episode) }
                .onSuccess { engine.organizer.log.add("Deleted watched $name (${DownloadsCore.sizeText(it)})") }
                .onFailure { engine.organizer.log.add("Could not delete watched $name: ${it.message}") }
                .map { name }.getOrNull()
        }
    }
}
