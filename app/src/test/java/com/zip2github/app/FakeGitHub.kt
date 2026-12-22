package com.zip2github.app

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** Kleiner GitHub-Nachbau mit echten Git-Blob-Prüfsummen für das Repo "o/r". */
class FakeGitHub {
    private class Tree(val entries: Map<String, String>)

    val calls = CopyOnWriteArrayList<String>()
    val branches = HashMap<String, String>()
    val secrets = LinkedHashSet<String>()
    val blobs = HashMap<String, ByteArray>()
    private val trees = HashMap<String, Tree>()
    private val commits = HashMap<String, String>()
    private var counter = 0

    /** Kann einzelne Requests abfangen (Fehler, Verzögerung); null = normal bearbeiten. */
    @Volatile
    var intercept: (method: String, path: String) -> MockResponse? = { _, _ -> null }

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = handle(request)
        }
        start()
    }
    val url: String get() = "http://127.0.0.1:${server.port}"

    fun close() = server.shutdown()

    fun seedBranch(branch: String, files: Map<String, String>) {
        val tree = storeTree(files.mapValues { storeBlob(it.value.toByteArray()) })
        branches[branch] = storeCommit(tree)
    }

    fun filesOn(branch: String): Map<String, ByteArray> =
        trees.getValue(commits.getValue(branches.getValue(branch))).entries.mapValues { blobs.getValue(it.value) }

    fun count(prefix: String) = calls.count { it.startsWith(prefix) }

    private fun storeBlob(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${bytes.size}\u0000".toByteArray())
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }.also { blobs[it] = bytes }
    }

    private fun storeTree(entries: Map<String, String>): String =
        "tree" + entries.toSortedMap().toString().hashCode().toUInt().toString(16).also { trees["tree$it"] = Tree(entries) }

    private fun storeCommit(tree: String): String = "commit${counter++}xyz".also { commits[it] = tree }

    @Synchronized
    private fun handle(request: RecordedRequest): MockResponse {
        val method = request.method!!
        val path = request.path!!
        calls.add("$method $path")
        intercept(method, path)?.let { return it }
        val route = path.substringBefore('?').removePrefix("/repos/o/r")
        fun body() = JSONObject(request.body.readUtf8())
        return when {
            path == "/user/repos" -> {
                val def = "main"
                seedBranch(def, mapOf("README.md" to "# r"))
                repoJson(def)
            }
            path.startsWith("/user/repos?") -> {
                val page = Regex("[?&]page=(\\d+)").find(path)!!.groupValues[1].toInt()
                val items = JSONArray()
                if (page <= 2) repeat(if (page == 1) 100 else 5) { items.put(repoObject("r$page-$it")) }
                if (page == 2) {
                    items.put(repoObject("archiv").put("archived", true))
                    items.put(repoObject("nurlesen").put("permissions", JSONObject().put("push", false)))
                }
                ok(items.toString())
            }
            route == "" -> repoJson("main")
            route.startsWith("/git/ref/heads/") -> {
                val sha = branches[decode(route.removePrefix("/git/ref/heads/"))]
                if (sha == null) notFound() else ok("""{"object":{"sha":"$sha"}}""")
            }
            method == "GET" && route.startsWith("/git/commits/") ->
                ok("""{"tree":{"sha":"${commits.getValue(route.substringAfterLast('/'))}"}}""")
            method == "GET" && route.startsWith("/git/trees/") -> {
                val array = JSONArray()
                trees.getValue(route.substringAfterLast('/')).entries.forEach { (p, sha) ->
                    array.put(JSONObject().put("path", p).put("type", "blob").put("sha", sha))
                }
                ok(JSONObject().put("tree", array).put("truncated", false).toString())
            }
            route == "/git/blobs" ->
                ok("""{"sha":"${storeBlob(Base64.getDecoder().decode(body().getString("content")))}"}""")
            route == "/git/trees" -> {
                val json = body()
                val entries = HashMap(
                    json.optString("base_tree").takeIf { it.isNotEmpty() }?.let { trees.getValue(it).entries }.orEmpty()
                )
                val array = json.getJSONArray("tree")
                for (i in 0 until array.length()) {
                    val e = array.getJSONObject(i)
                    entries[e.getString("path")] = if (e.has("content")) {
                        storeBlob(e.getString("content").toByteArray())
                    } else {
                        e.getString("sha").also { check(it in blobs) { "Unbekannter Blob $it" } }
                    }
                }
                ok("""{"sha":"${storeTree(entries)}"}""")
            }
            route == "/git/commits" -> ok("""{"sha":"${storeCommit(body().getString("tree"))}"}""")
            method == "PATCH" && route.startsWith("/git/refs/heads/") -> {
                branches[decode(route.removePrefix("/git/refs/heads/"))] = body().getString("sha")
                ok("{}")
            }
            route == "/git/refs" -> {
                val json = body()
                branches[json.getString("ref").removePrefix("refs/heads/")] = json.getString("sha")
                ok("{}")
            }
            route.startsWith("/branches/") && route.endsWith("/rename") -> {
                val old = decode(route.removePrefix("/branches/").removeSuffix("/rename"))
                branches[body().getString("new_name")] = branches.remove(old)!!
                ok("{}")
            }
            method == "PUT" && route.startsWith("/contents/") -> {
                val json = body()
                val sha = storeBlob(Base64.getDecoder().decode(json.getString("content")))
                val commit = storeCommit(storeTree(mapOf(decode(route.removePrefix("/contents/")) to sha)))
                branches[json.getString("branch")] = commit
                ok("""{"commit":{"sha":"$commit"}}""")
            }
            route == "/actions/secrets/public-key" ->
                ok("""{"key_id":"1","key":"${Base64.getEncoder().encodeToString(ByteArray(32) { 9 })}"}""")
            method == "PUT" && route.startsWith("/actions/secrets/") -> {
                secrets.add(route.substringAfterLast('/'))
                ok("")
            }
            route == "/actions/secrets" ->
                ok(JSONObject().put("secrets", JSONArray(secrets.map { JSONObject().put("name", it) })).toString())
            route == "/releases" -> ok("""{"html_url":"https://example.invalid/release"}""")
            else -> notFound()
        }
    }

    private fun decode(segment: String) = java.net.URLDecoder.decode(segment, "UTF-8")
    private fun repoObject(name: String) = JSONObject()
        .put("name", name).put("full_name", "o/$name").put("owner", JSONObject().put("login", "o"))
        .put("html_url", "https://github.com/o/$name").put("default_branch", "main")

    private fun repoJson(defaultBranch: String) = ok(repoObject("r").put("default_branch", defaultBranch).toString())
    private fun ok(body: String) = MockResponse().setBody(body)
    private fun notFound() = MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}""")
}
