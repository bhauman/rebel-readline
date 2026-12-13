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

(def ^:private client-projects
  {:clojure ["rebel-readline"]
   :nrepl ["rebel-readline" "rebel-readline-nrepl"]
   :cljs ["rebel-readline" "rebel-readline-cljs"]})

(defn target-deps
  "Returns the deps.edn map for a target.

  `:client` is :clojure, :nrepl or :cljs. `:target` is \"local\" for the sibling checkout, or a released version such
  as \"0.1.11\". `:jline` optionally overrides the JLine version."
  [{:keys [client target jline]}]
  {:deps
   (into {'org.clojure/clojure {:mvn/version "1.12.0"}}
         cat
         [(for [project (client-projects client)]
            [(symbol "com.bhauman" project)
             (if (= "local" target)
               {:local/root (.getCanonicalPath (io/file ".." project))}
               {:mvn/version target})])
          (when jline
            (map #(vector % {:mvn/version jline}) jline-artifacts))])})

(defn- resolve-classpath [deps]
  (let [{:keys [exit out err]}
        (shell/sh "clojure" "-Srepro" "-Sdeps" (pr-str deps) "-Spath"
                  ;; any directory without a deps.edn of its own
                  :dir (System/getProperty "java.io.tmpdir"))]
    (when-not (zero? exit)
      (throw (ex-info (str "Could not resolve a classpath\n" err) deps)))
    (string/trim out)))

(defn classpath [options]
  (resolve-classpath (target-deps options)))

;; The server's version is fixed so that comparing two targets compares only the
;; clients. Servers on nREPL 1.3.1 stop answering after an interrupt.
(defn server-classpath []
  (resolve-classpath
   '{:deps {org.clojure/clojure {:mvn/version "1.12.0"}
            nrepl/nrepl {:mvn/version "1.8.0"}}}))

(defn jline-version
  "Returns the version of the jline-reader jar on `classpath`."
  [classpath]
  (second (re-find #"jline-reader-([^/\\]+)\.jar" classpath)))
