(ns rebel-integration.runner
  "Runs the tests in parallel, since nearly all of their time is spent waiting
  for a child JVM to start."
  (:require
   [clojure.string :as string]
   [clojure.test :as test]
   [clojure.tools.cli :as cli]
   [rebel-integration.server :as server]
   [rebel-integration.target :as target]
   [rebel-integration.terminal :as terminal])
  (:import
   [java.io StringWriter]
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
    rebel-integration.nrepl-test])

(def cli-options
  [["-t" "--target TARGET" "Released version such as 0.1.11, or local for ../rebel-readline"
    :default "local"]
   ["-j" "--jline VERSION" "Override the JLine version of the target"]
   ["-c" "--client CLIENT" "clojure, nrepl or all"
    :default "all"
    :validate [#{"clojure" "nrepl" "all"} "Must be clojure, nrepl or all"]]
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
  "True unless the test or its namespace has `:only-client` metadata that names
  another client."
  [client v]
  (let [only (or (:only-client (meta v))
                 (:only-client (meta (:ns (meta v)))))]
    (or (nil? only) (= client only))))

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

(defn- run-client
  "Runs the matching tests against one client and returns the total counters."
  [client {:keys [target only jobs] :as options}]
  (let [tests (find-tests client only)
        classpath (target/classpath (assoc options :client client))
        run #(binding [terminal/*client* (assoc % :kind client :classpath classpath)]
               (run-tests tests jobs))]
    (println (format "\n%s client, rebel-readline %s with JLine %s"
                     (name client) target (target/jline-version classpath)))
    (cond
      (empty? tests) {}
      (= :clojure client) (run {:main "rebel-readline.main"})
      :else (server/with-server [server]
              (run {:main "rebel-readline.nrepl.main"
                    :port (:port server)
                    :args ["--port" (str (:port server))]})))))

(defn -main [& args]
  (let [{:keys [options errors summary]} (cli/parse-opts args cli-options)
        {:keys [client]} options]
    (cond
      errors (do (run! println errors) (System/exit 2))
      (:help options) (println summary)
      :else
      (do
        (apply require test-namespaces)
        (let [clients (if (= "all" client) [:clojure :nrepl] [(keyword client)])
              {:keys [test pass fail error]} (apply merge-with +
                                                    (map #(run-client % options) clients))]
          (when-not test
            (println "No test matches" (:only options))
            (System/exit 2))
          (println (format "\n%d tests, %d assertions passed, %d failed, %d errors"
                           test pass fail error))
          (shutdown-agents)
          (System/exit (if (zero? (+ fail error)) 0 1)))))))
