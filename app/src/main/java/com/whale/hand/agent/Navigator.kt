package com.whale.hand.agent

import android.util.Log
import com.whale.hand.service.AgentAccessibilityService

object Navigator {

    private const val TAG = "Navigator"

    fun findPath(
        pkg: PackageStore.WhPackage,
        fromPageId: String,
        toPageId: String
    ): List<PackageStore.NavEdge>? {
        if (fromPageId == toPageId) return emptyList()
        if (pkg.pages[toPageId] == null) return null

        val adj = HashMap<String, MutableList<PackageStore.NavEdge>>()
        for (e in pkg.edges) {
            adj.getOrPut(e.from) { ArrayList() }.add(e)
        }

        val prev = HashMap<String, Pair<String, PackageStore.NavEdge>>()
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(fromPageId)
        visited.add(fromPageId)

        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur == toPageId) break
            for (e in adj[cur].orEmpty()) {
                val next = e.to
                if (next.isBlank() || visited.contains(next)) continue
                visited.add(next)
                prev[next] = cur to e
                queue.add(next)
            }
        }

        if (!visited.contains(toPageId)) return null
        val path = ArrayList<PackageStore.NavEdge>()
        var cur = toPageId
        while (cur != fromPageId) {
            val p = prev[cur] ?: return null
            path.add(p.second)
            cur = p.first
        }
        path.reverse()
        return path
    }

    fun executeEdge(svc: AgentAccessibilityService, edge: PackageStore.NavEdge): Boolean {
        Log.i(TAG, "exec edge: ${edge.type} ${edge.text} ${edge.from}->${edge.to}")
        return when (edge.type) {
            "tap" -> {
                if (edge.text.isBlank()) false
                else svc.tapText(edge.text)
            }
            "scroll" -> {
                val forward = !edge.text.contains("back", true)
                svc.scrollContainer(forward)
            }
            "back" -> svc.globalBack()
            "home" -> svc.globalHome()
            else -> false
        }
    }
}