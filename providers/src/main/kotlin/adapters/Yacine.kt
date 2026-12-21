package adapters

import app.anashot.api.*
import org.json.JSONObject

class Yacine : Feed("yacine", yacineBase) {
    override fun listMatches(windowUtc: WindowUtc) = parse(request("/events"), windowUtc)

    internal fun parse(root: JSONObject, window: WindowUtc) =
        root.getJSONArray("data").rows().mapNotNull { row ->
            if (row.flag("is_hide")) return@mapNotNull null
            val ref = row.number("id") ?: return@mapNotNull null
            row.event(ref.toString(), row.team("team_1", "home_goals"), row.team("team_2", "away_goals"),
                row.text("champions"), window)
        }

    override fun resolve(eventRef: String): List<Stream> {
        val root = request("/event/${eventRef.toLong()}")
        return (root.optJSONArray("data") ?: root.getJSONArray("links")).rows()
            .mapNotNull { it.stream() }.distinctBy { it.url to it.headers }
    }
}
