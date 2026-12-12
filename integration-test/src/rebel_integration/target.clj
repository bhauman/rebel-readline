(ns rebel-integration.target
  "Resolves the classpath of the rebel-readline version under test."
  (:require
   [clojure.java.io :as io]
   [clojure.java.shell :as shell]
   [clojure.string :as string]))

(def ^:private jline-artifacts
  '[org.jline/jline-reader
    org.jline/jline-terminal
    org.jline/jline-terminal-jni
    org.jline/jline-terminal-ffm])

(defn target-deps
  "Returns the deps.edn map for a target.

  `:target` is \"local\" for the sibling checkout, or a released version such
  as \"0.1.11\". `:jline` optionally overrides the JLine version."
  [{:keys [target jline]}]
  {:deps
   (into {'org.clojure/clojure {:mvn/version "1.12.0"}
          'com.bhauman/rebel-readline
          (if (= "local" target)
            {:local/root (.getCanonicalPath (io/file "../rebel-readline"))}
            {:mvn/version target})}
         (when jline
           (map #(vector % {:mvn/version jline}) jline-artifacts)))})

(defn classpath [options]
  (let [{:keys [exit out err]}
        (shell/sh "clojure" "-Srepro" "-Sdeps" (pr-str (target-deps options)) "-Spath"
                  ;; any directory without a deps.edn of its own
                  :dir (System/getProperty "java.io.tmpdir"))]
    (when-not (zero? exit)
      (throw (ex-info (str "Could not resolve the target classpath\n" err) options)))
    (string/trim out)))

(defn jline-version
  "Returns the version of the jline-reader jar on `classpath`."
  [classpath]
  (second (re-find #"jline-reader-([^/\\]+)\.jar" classpath)))
