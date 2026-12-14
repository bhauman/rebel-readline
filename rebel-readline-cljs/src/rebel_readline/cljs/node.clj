(ns rebel-readline.cljs.node
  "Support for ClojureScript's own Node REPL environment, `cljs.repl.node`.
  The functions here do nothing special for any other environment."
  (:require
   [cljs.repl.node :as node])
  (:import
   [cljs.repl.node NodeEnv]
   [java.util Map]
   [java.util.concurrent LinkedBlockingQueue]
   [org.jline.terminal Terminal Terminal$Signal Terminal$SignalHandler]))

;; cljs.repl.node keeps a result queue and the output streams for each thread
;; that called -setup, by thread name, and an evaluation on any other thread
;; fails. Calling -setup here would also make this thread responsible for
;; stopping Node, so this only adds the entries.
(defn call-on-new-thread
  "Calls `f` on the current thread, which must be a new one with a unique name,
  so that it can evaluate in `repl-env`. `parent` is the name of the REPL's
  thread, from `cljs.repl.node/thread-name`. Output goes to the current `*out*`
  and `*err*` until `f` returns, and to the REPL's after that."
  [repl-env parent f]
  (if-not (instance? NodeEnv repl-env)
    (f)
    (let [id (node/thread-name)
          streams [[node/outs *out*] [node/errs *err*]]]
      (.put ^Map node/results id (LinkedBlockingQueue.))
      (doseq [[^Map by-thread stream] streams]
        (.put by-thread id stream))
      (try
        (f)
        (finally
          (.remove ^Map node/results id)
          ;; Node labels output with the last thread that evaluated, so a timer
          ;; can still print under this name
          (doseq [[^Map by-thread _] streams]
            (if-let [stream (.get by-thread parent)]
              (.put by-thread id stream)
              (.remove by-thread id))))))))

;; Ctrl-C in a terminal interrupts every process in the foreground, Node
;; included, while the line reader only means to clear the line. Ctrl-C during an
;; evaluation still has to end everything. Without a handler of our own it ends
;; the JVM without running shutdown hooks, because JLine restores the system's
;; default action after reading a line, and not the JVM's.
(defn ignore-interrupts!
  "Keeps Ctrl-C from stopping the Node process of `repl-env`, which then stops
  when this JVM exits, as it does on Ctrl-C during an evaluation. Returns true
  once that is done, or when there is nothing to do, and false if Node has not
  started yet."
  [repl-env ^Terminal terminal]
  (cond
    (not (instance? NodeEnv repl-env)) true
    (nil? @(:socket repl-env)) false
    :else
    (let [^Process process @(:proc repl-env)]
      (.addShutdownHook (Runtime/getRuntime)
                        (Thread. #(.destroyForcibly process)))
      (.handle terminal Terminal$Signal/INT
               (reify Terminal$SignalHandler
                 (handle [_ _] (System/exit 130))))
      (node/node-eval repl-env "process.on('SIGINT', function () {}); null;")
      true)))
