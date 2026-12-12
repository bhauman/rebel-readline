(ns rebel-integration.runner
  (:require
   [clojure.test :as test]
   [clojure.tools.cli :as cli]
   [rebel-integration.smoke-test]
   [rebel-integration.target :as target]
   [rebel-integration.terminal :as terminal]))

(def cli-options
  [["-t" "--target TARGET" "Released version such as 0.1.11, or local for ../rebel-readline"
    :default "local"]
   ["-j" "--jline VERSION" "Override the JLine version of the target"]
   ["-o" "--only TEST" "Run a single test by name"]
   ["-h" "--help"]])

(defn- run [only]
  (if only
    (if-let [v (ns-resolve 'rebel-integration.smoke-test (symbol only))]
      (test/run-test-var v)
      (throw (ex-info (str "No test named " only) {})))
    (test/run-tests 'rebel-integration.smoke-test)))

(defn -main [& args]
  (let [{:keys [options errors summary]} (cli/parse-opts args cli-options)]
    (cond
      errors (do (run! println errors) (System/exit 2))
      (:help options) (println summary)
      :else
      (let [classpath (target/classpath options)]
        (println "rebel-readline" (:target options)
                 "with JLine" (target/jline-version classpath))
        (let [{:keys [fail error]} (binding [terminal/*classpath* classpath]
                                     (run (:only options)))]
          (shutdown-agents)
          (System/exit (if (zero? (+ fail error)) 0 1)))))))
