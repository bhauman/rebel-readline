(ns rebel-integration.runner
  "Runs the tests in parallel, since nearly all of their time is spent waiting
  for a child JVM to start."
  (:require
   [clojure.string :as string]
   [clojure.test :as test]
   [clojure.tools.cli :as cli]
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
    rebel-integration.evaluation-test])

(def cli-options
  [["-t" "--target TARGET" "Released version such as 0.1.11, or local for ../rebel-readline"
    :default "local"]
   ["-j" "--jline VERSION" "Override the JLine version of the target"]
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

(defn- find-tests [text]
  (->> test-namespaces
       (mapcat (comp vals ns-interns))
       (filter (comp :test meta))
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

(defn -main [& args]
  (let [{:keys [options errors summary]} (cli/parse-opts args cli-options)]
    (cond
      errors (do (run! println errors) (System/exit 2))
      (:help options) (println summary)
      :else
      (let [classpath (target/classpath options)
            _ (apply require test-namespaces)
            tests (find-tests (:only options))]
        (when (empty? tests)
          (println "No test matches" (:only options))
          (System/exit 2))
        (println "rebel-readline" (:target options)
                 "with JLine" (target/jline-version classpath))
        (let [{:keys [pass fail error]} (binding [terminal/*classpath* classpath]
                                          (run-tests tests (:jobs options)))]
          (println (format "\n%d tests, %d assertions passed, %d failed, %d errors"
                           (count tests) pass fail error))
          (shutdown-agents)
          (System/exit (if (zero? (+ fail error)) 0 1)))))))
