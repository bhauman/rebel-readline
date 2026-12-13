(ns rebel-integration.terminal
  "Runs a rebel-readline REPL in a child JVM attached to a pseudo-terminal, and
  keeps an emulated screen of what a person would be looking at.

  Always wait for a screen state with `wait-for`; never sleep."
  (:require
   [clojure.java.io :as io]
   [clojure.string :as string]
   [clojure.test :as test])
  (:import
   [com.pty4j PtyProcess PtyProcessBuilder WinSize]
   [java.io InputStreamReader]
   [java.nio.charset StandardCharsets]
   [java.nio.file Files]
   [java.nio.file.attribute FileAttribute]
   [org.jline.builtins ScreenTerminal]))

(def default-size {:rows 30 :cols 100})

(def ^:dynamic *client*
  "The program under test, as a map:

  :java       the java command, \"java\" by default
  :jvm-opts   options for it
  :classpath
  :entry      function that returns the arguments for clojure.main
  :args       command line arguments the program always needs
  :user-ns    the namespace its prompt starts in
  :core-ns    the namespace of its core library
  :port       of the shared server, for the nREPL client"
  nil)

(defn prompt []
  (str (:user-ns *client*) "=>"))

(defn user-var
  "Returns the full name of a var defined at the prompt."
  [var-name]
  (str (:user-ns *client*) "/" var-name))

(defn core-var [var-name]
  (str (:core-ns *client*) "/" var-name))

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

(defn- cells [{:keys [^ScreenTerminal screen size]}]
  (let [{:keys [rows cols]} @size
        buffer (long-array (* rows cols))]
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

(defn temp-dir []
  (.toFile (Files/createTempDirectory "rebel-integration" (make-array FileAttribute 0))))

(defn environment
  "The parent environment without the variables that change how rebel-readline
  looks, and with CLJ_CONFIG pointing at `dir`."
  [dir]
  (-> (into {} (System/getenv))
      (dissoc "XDG_CONFIG_HOME" "NREPL_CONFIG_DIR" "COLORFGBG" "JAVA_TOOL_OPTIONS")
      (assoc "TERM" "xterm-256color"
             "CLJ_CONFIG" (str dir))))

(defn start-repl!
  "Starts a REPL. Options:

  :args    extra command line arguments
  :config  merged into the contents of rebel_readline.edn
  :size    `{:rows n :cols n}`
  :dir     home and working directory, which holds the config and history"
  [{:keys [args config size dir]}]
  (let [dir (or dir (temp-dir))
        {:keys [rows cols] :as size} (merge default-size size)
        _ (spit (io/file dir "rebel_readline.edn")
                (pr-str (merge {:color-theme :dark-screen-theme} config)))
        {:keys [java jvm-opts classpath entry]} *client*
        command (concat [(or java "java") (str "-Duser.home=" dir)]
                        jvm-opts
                        ["-cp" classpath "clojure.main"]
                        (entry)
                        (:args *client*)
                        args)
        process (-> (PtyProcessBuilder. (into-array String command))
                    (.setDirectory (str dir))
                    (.setEnvironment (environment dir))
                    (.setInitialRows (int rows))
                    (.setInitialColumns (int cols))
                    (.start))
        repl {:process process
              :dir dir
              :size (atom size)
              :raw (atom "")
              :screen (ScreenTerminal. cols rows)}]
    (doto (Thread. #(pump! repl) "screen-pump")
      (.setDaemon true)
      (.start))
    repl))

(defn stop-repl! [{:keys [^PtyProcess process]}]
  (.destroyForcibly process)
  (.waitFor process))

(defn delete-dir! [dir]
  (run! io/delete-file (reverse (file-seq dir))))

(defn call-with-temp-dir [f]
  (let [dir (temp-dir)]
    (try
      (f dir)
      (finally (delete-dir! dir)))))

(defn resize!
  "Changes the size of the terminal, as dragging a window's corner would."
  [{:keys [^PtyProcess process ^ScreenTerminal screen size]} {:keys [rows cols] :as new-size}]
  (.setSize screen cols rows)
  (reset! size new-size)
  (.setWinSize process (WinSize. cols rows)))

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
   :ctrl-k "\u000b"
   :ctrl-r "\u0012"
   :ctrl-s "\u0013"
   :ctrl-x "\u0018"
   :ctrl-y "\u0019"
   :undo "\u001f"
   :backspace "\u007f"
   :escape "\u001b"
   :alt-b "\u001bb"
   :alt-d "\u001bd"})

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
  (= (prompt) (peek (screen-lines repl))))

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

(defn run-with-repl [options f]
  (if-not (:dir options)
    (call-with-temp-dir #(run-with-repl (assoc options :dir %) f))
    (let [repl (start-repl! options)]
      (try
        (wait-for repl "the first prompt" at-prompt? 60000)
        (f repl)
        (catch clojure.lang.ExceptionInfo e
          (when-not (= ::abandoned (:type (ex-data e)))
            (throw e)))
        (finally (stop-repl! repl))))))

(defmacro with-repl
  "Runs `body` with `repl` bound to a new REPL that is waiting at its prompt.
  See `start-repl!` for `options`."
  [[repl options] & body]
  `(run-with-repl ~options (fn [~repl] ~@body)))

;; ----------------------------------------
;; Common steps
;; ----------------------------------------

(defn eval!
  "Enters `form`, then waits for `result` on a line of its own and a prompt.
  Output left by an earlier evaluation of the same form does not count."
  [repl form result]
  (let [entered (str (prompt) " " form)
        times-entered #(count (filter #{entered} (screen-lines %)))
        before (times-entered repl)]
    (enter! repl form)
    (wait-for repl (str form " to give " result)
              #(and (< before (times-entered %))
                    (some #{result}
                          (take-while (complement #{entered}) (rseq (screen-lines %))))
                    (at-prompt? %)))))

(defn answer-read-line!
  "Answers a `read-line` in the running evaluation with one or more x's.

  The nREPL client turns echo off, and ignores Enter, until the server asks for
  input. Nothing on the screen shows when that happens, so this types until the
  terminal echoes."
  [repl]
  (wait-for repl "typed input to be echoed"
            #(do (type! % "x") (shows? % #"(?m)^x+$")))
  (press! repl :enter))

(defn cancel-line!
  "Abandons the current line. Keys sent before the new prompt appears can still
  land on the old line, so this waits for it."
  [repl]
  (press! repl :ctrl-c)
  (wait-for repl "a new prompt after Ctrl-C" at-prompt?))

(defn editing?
  "True when `text` is what follows the latest prompt on the screen, ignoring
  anything displayed below it."
  [repl text]
  (let [line (->> (screen-lines repl)
                  (filter #(string/starts-with? % (prompt)))
                  last)]
    (= (str (prompt) " " text) line)))

(defn shows-form?
  "True when a form that was entered as `lines` is on the screen, with the
  prompt before the first line and the continuation prompt before the others."
  [repl & lines]
  (let [continuation (format (str "%" (count (prompt)) "s ") "#_=>")]
    (shows? repl (string/join (str "\n" continuation)
                              (cons (str (prompt) " " (first lines)) (rest lines))))))
