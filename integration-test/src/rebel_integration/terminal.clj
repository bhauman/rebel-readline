(ns rebel-integration.terminal
  "Runs a rebel-readline REPL in a child JVM attached to a pseudo-terminal, and
  keeps an emulated screen of what a person would be looking at.

  Always wait for a screen state with `wait-for`; never sleep."
  (:require
   [clojure.java.io :as io]
   [clojure.string :as string]
   [clojure.test :as test])
  (:import
   [com.pty4j PtyProcess PtyProcessBuilder]
   [java.io InputStreamReader]
   [java.nio.charset StandardCharsets]
   [java.nio.file Files]
   [java.nio.file.attribute FileAttribute]
   [org.jline.builtins ScreenTerminal]))

(def rows 30)
(def cols 100)
(def prompt "user=>")

(def ^:dynamic *classpath*
  "Classpath of the rebel-readline version under test."
  nil)

;; ----------------------------------------
;; Reading the screen
;; ----------------------------------------

;; ScreenTerminal packs a cell into a long: the character in the low 32 bits,
;; then 12 bits each of background and foreground (4 bits per r, g, b channel),
;; then the underline/inverse/conceal/bold flags, then fg-set/bg-set.
(defn- cell->clj [^long cell]
  (let [attr (unsigned-bit-shift-right cell 32)]
    {:char (char (bit-and cell 0xffff))
     :bold? (bit-test attr 27)
     :fg (when (bit-test attr 28)
           (format "%03x" (bit-and (bit-shift-right attr 12) 0xfff)))}))

(defn- cells [{:keys [^ScreenTerminal screen]}]
  (let [buffer (long-array (* rows cols))]
    (.dump screen buffer 0 0 rows cols (int-array 2))
    (mapv #(mapv cell->clj %) (partition cols buffer))))

(defn- row-text [row]
  (string/trimr (apply str (map :char row))))

(defn screen-lines
  "Returns the non-blank lines on the screen, top to bottom."
  [repl]
  (into [] (comp (map row-text) (remove string/blank?)) (cells repl)))

(defn screen-text [repl]
  (string/join "\n" (screen-lines repl)))

(defn style-of
  "Returns the `:fg` and `:bold?` of the last occurrence of `text` on screen.
  `:fg` is a three digit hex color, or nil for the terminal default."
  [repl text]
  (some (fn [row]
          (let [idx (.lastIndexOf ^String (row-text row) ^String text)]
            (when-not (neg? idx)
              (select-keys (nth row idx) [:fg :bold?]))))
        (rseq (cells repl))))

;; ----------------------------------------
;; Lifecycle
;; ----------------------------------------

(defn alive? [{:keys [^PtyProcess process]}]
  (.isAlive process))

(defn send! [{:keys [^PtyProcess process]} ^String s]
  (doto (.getOutputStream process)
    (.write (.getBytes s StandardCharsets/UTF_8))
    (.flush)))

(defn- pump!
  "Feeds child output to the screen, and answers any query it makes of the
  terminal, until the child goes away."
  [{:keys [^PtyProcess process ^ScreenTerminal screen raw] :as repl}]
  (let [reader (InputStreamReader. (.getInputStream process) StandardCharsets/UTF_8)
        buffer (char-array 8192)]
    (try
      (loop []
        (let [n (.read reader buffer)]
          (when-not (neg? n)
            (let [s (String. buffer 0 n)]
              (swap! raw #(let [all (str % s)]
                            (subs all (max 0 (- (count all) 2000)))))
              (.write screen s)
              (when-let [reply (not-empty (.read screen))]
                (send! repl reply)))
            (recur))))
      ;; reading from a closed pseudo-terminal throws on some platforms
      (catch java.io.IOException _ nil))))

(defn- temp-dir []
  (.toFile (Files/createTempDirectory "rebel-integration" (make-array FileAttribute 0))))

(defn- environment
  "The parent environment without the variables that change how rebel-readline
  looks, and with CLJ_CONFIG pointing at `dir`."
  [dir]
  (-> (into {} (System/getenv))
      (dissoc "XDG_CONFIG_HOME" "COLORFGBG" "JAVA_TOOL_OPTIONS")
      (assoc "TERM" "xterm-256color"
             "CLJ_CONFIG" (str dir))))

(defn start-repl! []
  (let [dir (temp-dir)
        _ (spit (io/file dir "rebel_readline.edn")
                (pr-str {:color-theme :dark-screen-theme}))
        command ["java" (str "-Duser.home=" dir) "-cp" *classpath*
                 "clojure.main" "-m" "rebel-readline.main"]
        process (-> (PtyProcessBuilder. (into-array String command))
                    (.setDirectory (str dir))
                    (.setEnvironment (environment dir))
                    (.setInitialRows (int rows))
                    (.setInitialColumns (int cols))
                    (.start))
        repl {:process process
              :dir dir
              :raw (atom "")
              :screen (ScreenTerminal. cols rows)}]
    (doto (Thread. #(pump! repl) "screen-pump")
      (.setDaemon true)
      (.start))
    repl))

(defn stop-repl! [{:keys [^PtyProcess process dir]}]
  (.destroyForcibly process)
  (.waitFor process)
  (run! io/delete-file (reverse (file-seq dir))))

;; ----------------------------------------
;; Test vocabulary
;; ----------------------------------------

(def ^:private key-codes
  {:enter "\r"
   :tab "\t"
   :ctrl-a "\u0001"
   :ctrl-c "\u0003"
   :ctrl-d "\u0004"
   :ctrl-e "\u0005"
   :ctrl-x "\u0018"})

;; The bytes an arrow key sends depend on a mode the application sets, so the
;; emulator has to translate them. "~A" is its notation for the up key.
(def ^:private cursor-keys
  {:up "~A" :down "~B" :right "~C" :left "~D"})

(defn press! [{:keys [^ScreenTerminal screen] :as repl} & ks]
  (doseq [k ks]
    (send! repl (or (key-codes k)
                    (some->> (cursor-keys k) (.pipe screen))
                    (throw (ex-info "Unknown key" {:key k}))))))

(defn type! [repl text]
  (send! repl text))

(defn enter! [repl text]
  (type! repl text)
  (press! repl :enter))

(defn at-prompt?
  "True when the last line is an empty prompt."
  [repl]
  (= prompt (peek (screen-lines repl))))

(defn shows?
  "True when `x`, a string or regex, is somewhere on the screen."
  [repl x]
  (if (string? x)
    (string/includes? (screen-text repl) x)
    (boolean (re-find x (screen-text repl)))))

(defn shows-line?
  "True when some whole line equals `line`, ignoring trailing space."
  [repl line]
  (boolean (some #{line} (screen-lines repl))))

(defn describe [{:keys [^PtyProcess process raw] :as repl}]
  (str "process: " (if (alive? repl) "running" (str "exited with code " (.exitValue process)))
       "\n--- screen ---\n" (screen-text repl)
       "\n--- last raw output ---\n" (pr-str @raw)))

(defn wait-until
  "Polls until `(pred repl)` is truthy. Returns false if that does not happen
  within `timeout-ms`, or if the REPL exits first."
  [repl pred timeout-ms]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (cond
        (pred repl) true
        ;; the pump may still be drawing the last output of a finished process
        (not (alive? repl)) (do (Thread/sleep 100) (boolean (pred repl)))
        (< deadline (System/currentTimeMillis)) false
        :else (do (Thread/sleep 20) (recur))))))

(defmacro wait-for
  "Asserts that `pred`, a function of the REPL, becomes true. A failure reports
  the screen, and abandons the test because later steps would be meaningless."
  ([repl what pred] `(wait-for ~repl ~what ~pred 10000))
  ([repl what pred timeout-ms]
   `(let [repl# ~repl]
      (if (wait-until repl# ~pred ~timeout-ms)
        (test/do-report {:type :pass})
        (do
          (test/do-report {:type :fail
                           :message (str "Waiting for: " ~what "\n" (describe repl#))
                           :expected '~pred
                           :actual 'timeout-or-exit})
          (throw (ex-info "abandoned" {:type ::abandoned})))))))

(defn run-with-repl [f]
  (let [repl (start-repl!)]
    (try
      (wait-for repl "the first prompt" at-prompt? 60000)
      (f repl)
      (catch clojure.lang.ExceptionInfo e
        (when-not (= ::abandoned (:type (ex-data e)))
          (throw e)))
      (finally (stop-repl! repl)))))

(defmacro with-repl
  "Runs `body` with `repl` bound to a new REPL that is waiting at its prompt."
  [[repl] & body]
  `(run-with-repl (fn [~repl] ~@body)))
