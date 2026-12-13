(ns rebel-integration.runner
  "Runs the tests in parallel, since nearly all of their time is spent waiting
  for a child JVM to start."
  (:require
   [clojure.java.shell :as shell]
   [clojure.string :as string]
   [clojure.test :as test]
   [clojure.tools.cli :as cli]
   [rebel-integration.server :as server]
   [rebel-integration.target :as target]
   [rebel-integration.terminal :as terminal])
  (:import
   [java.io StringWriter]
   [java.net ServerSocket]
   [java.util.concurrent Callable ExecutorService Executors Future]))

(def test-namespaces
  '[rebel-integration.smoke-test
    rebel-integration.completion-test
    rebel-integration.inspection-test
    rebel-integration.editing-test
    rebel-integration.history-test
    rebel-integration.command-test
    rebel-integration.config-test
    rebel-integration.evaluation-test
    rebel-integration.nrepl-test
    rebel-integration.cljs-test])

(defn- default-cljs-java []
  (or (try
        (let [{:keys [exit out]} (shell/sh "jenv" "prefix" :dir "../rebel-readline-cljs")]
          (when (zero? exit)
            (str (string/trim out) "/bin/java")))
        ;; jenv is not installed
        (catch java.io.IOException _ nil))
      "java"))

(defn- java-major-version [java]
  ;; prints to stderr, as in: openjdk version "21.0.2" 2024-01-16
  (some->> (:err (shell/sh java "-version"))
           (re-find #"version \"(\d+)")
           second
           parse-long))

(def cli-options
  [["-t" "--target TARGET" "Released version such as 0.1.11, or local for ../rebel-readline"
    :default "local"]
   ["-j" "--jline VERSION" "Override the JLine version of the target"]
   ["-c" "--client CLIENT" "clojure, nrepl, cljs or all"
    :default "all"
    :validate [#{"clojure" "nrepl" "cljs" "all"} "Must be clojure, nrepl, cljs or all"]]
   [nil "--cljs-java JAVA" "Java command for the cljs client, which needs Java 21 or newer"
    :default-fn (fn [_] (default-cljs-java))
    :default-desc "the one jenv selects for ../rebel-readline-cljs, or else java"]
   ["-o" "--only TEXT" "Run the tests whose namespace/name contains TEXT, such as smoke or eldoc"
    :default ""]
   ["-n" "--jobs N" "Number of REPLs to run at once"
    :default 4
    :parse-fn parse-long
    :validate [#(and % (pos? %)) "Must be a positive number"]]
   ["-h" "--help"]])

(defn- test-name [v]
  (let [{:keys [ns name]} (meta v)]
    (str (string/replace (str ns) "rebel-integration." "") "/" name)))

(defn- runs-on?
  "True unless `:clients` metadata on the test, or else on its namespace, is a
  set without `client`."
  [client v]
  (let [clients (or (:clients (meta v))
                    (:clients (meta (:ns (meta v)))))]
    (or (nil? clients) (contains? clients client))))

(defn- find-tests [client text]
  (->> test-namespaces
       (mapcat (comp vals ns-interns))
       (filter (comp :test meta))
       (filter (partial runs-on? client))
       (filter #(string/includes? (test-name %) text))
       (sort-by test-name)))

(defn- run-test
  "Runs one test var and returns its counters, printing its report in one piece."
  [v]
  (let [out (StringWriter.)
        started (System/currentTimeMillis)]
    (binding [test/*report-counters* (ref test/*initial-report-counters*)
              test/*test-out* out
              *out* out]
      (test/test-var v)
      (let [{:keys [fail error] :as counters} @test/*report-counters*]
        (locking run-test
          (.println System/out
                    (format "%-4s %-58s %5.1fs%s"
                            (if (zero? (+ fail error)) "ok" "FAIL")
                            (test-name v)
                            (/ (- (System/currentTimeMillis) started) 1000.0)
                            out)))
        counters))))

(defn- run-tests [tests jobs]
  (let [^ExecutorService pool (Executors/newFixedThreadPool jobs)]
    (try
      (->> (mapv #(.submit pool ^Callable (bound-fn [] (run-test %))) tests)
           (map #(.get ^Future %))
           (apply merge-with +))
      (finally (.shutdown pool)))))

;; Counts up through a range below the one that systems assign to outgoing
;; connections, so nothing takes the port before the REPL gets to use it.
(def ^:private last-port (atom (+ 20000 (rand-int 10000))))

(defn- free-port []
  (let [port (swap! last-port inc)]
    (if (try (.close (ServerSocket. port)) true
             (catch java.io.IOException _ false))
      port
      (recur))))

(defn- cljs-entry
  "Runs the real main function, but on a port known to be free. ClojureScript
  picks one at random, and hangs if another program is using it."
  []
  ["-e" (pr-str `(do (require 'rebel-readline.cljs.main 'cljs.repl.node)
                     (let [repl-env# @(resolve 'cljs.repl.node/repl-env)]
                       (with-redefs-fn
                         {(resolve 'cljs.repl.node/repl-env) #(repl-env# :port ~(free-port))}
                         (resolve 'rebel-readline.cljs.main/-main)))))])

(defn- call-with-client
  "Calls `f` with what `terminal/*client*` needs to know about `client`, apart
  from its classpath."
  [client {:keys [cljs-java]} f]
  (case client
    :clojure (f {:entry (constantly ["-m" "rebel-readline.main"])
                 :user-ns "user"
                 :core-ns "clojure.core"})
    :nrepl (server/with-server [{:keys [port]}]
             (f {:entry (constantly ["-m" "rebel-readline.nrepl.main"])
                 :args ["--port" (str port)]
                 :port port
                 :user-ns "user"
                 :core-ns "clojure.core"}))
    :cljs (f {:java cljs-java
              :jvm-opts ["--enable-native-access=ALL-UNNAMED"]
              :entry cljs-entry
              :user-ns "cljs.user"
              :core-ns "cljs.core"})))

(defn- run-client
  "Runs the matching tests against one client and returns the total counters."
  [client {:keys [target only jobs] :as options}]
  (when-let [tests (not-empty (find-tests client only))]
    (let [classpath (target/classpath (assoc options :client client))]
      (println (format "\n%s client, rebel-readline %s with JLine %s"
                       (name client) target (target/jline-version classpath)))
      (call-with-client
       client options
       #(binding [terminal/*client* (assoc % :classpath classpath)]
          (run-tests tests jobs))))))

(defn- check-cljs-java! [java]
  (let [version (java-major-version java)]
    (when-not (and version (<= 21 version))
      (println (format "The cljs client needs Java 21 or newer, but %s is version %s."
                       java (or version "unknown")))
      (println "Choose another with --cljs-java, or skip it with --client clojure or nrepl.")
      (System/exit 2))))

(defn -main [& args]
  (let [{:keys [options errors summary]} (cli/parse-opts args cli-options)
        {:keys [client]} options]
    (cond
      errors (do (run! println errors) (System/exit 2))
      (:help options) (println summary)
      :else
      (do
        (apply require test-namespaces)
        (let [clients (if (= "all" client) [:clojure :nrepl :cljs] [(keyword client)])
              _ (when (some #{:cljs} clients) (check-cljs-java! (:cljs-java options)))
              {:keys [test pass fail error]} (apply merge-with +
                                                    (map #(run-client % options) clients))]
          (when-not test
            (println "No test matches" (:only options))
            (System/exit 2))
          (println (format "\n%d tests, %d assertions passed, %d failed, %d errors"
                           test pass fail error))
          (shutdown-agents)
          (System/exit (if (zero? (+ fail error)) 0 1)))))))
