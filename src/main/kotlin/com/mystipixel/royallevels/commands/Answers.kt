package com.mystipixel.royallevels.commands

import com.mystipixel.royallevels.plugin
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The plugin itself: inside a command, `plugin` is the plain EcoPlugin the command was made with. */
internal val levels get() = plugin

/**
 * Runs [answer] on the main thread with what the database thread came back with. The console and RCON only show
 * what is sent before the command returns, so for them this waits for it. [slow] is the message when that takes too
 * long: [answer] is not run then.
 */
internal fun <T> answerLater(sender: CommandSender, future: CompletableFuture<T>, slow: String = "storage-slow",
                             answer: (T?, Throwable?) -> Unit) {
    if (sender is Player) {
        future.whenComplete { result: T?, error: Throwable? ->
            Bukkit.getScheduler().runTask(plugin, Runnable { answer(result, error) })
        }
        return
    }
    val result = try {
        future.get(10, TimeUnit.SECONDS) to null
    } catch (_: TimeoutException) {
        // it is still queued and may well go through, so this is not a failure
        sender.sendMessage(plugin.langYml.getMessage(slow))
        return
    } catch (e: Exception) {
        null to (e.cause ?: e)
    }
    answer(result.first, result.second)
}
