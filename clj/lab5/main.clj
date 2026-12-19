(ns main)

(def tx-attempts
  (atom 0))

(def tx-commits
  (atom 0))

(defn take-forks
  [forks left right]
  (let [result
        (dosync
          (swap! tx-attempts inc)
          (let [left-fork (nth forks left)
                right-fork (nth forks right)
                left-state (deref left-fork)
                right-state (deref right-fork)]
            (if (and (get left-state :available) (get right-state :available))
              (do
                (alter left-fork (fn [state]
                                   (assoc state
                                          :available false
                                          :uses (inc (get state :uses)))))
                (alter right-fork (fn [state]
                                    (assoc state
                                           :available false
                                           :uses (inc (get state :uses)))))
                true)
              false)))]
    (swap! tx-commits inc)
    result))

(defn release-forks
  [forks left right]
  (let [result
        (dosync
          (swap! tx-attempts inc)
          (alter (nth forks left) (fn [state] (assoc state :available true)))
          (alter (nth forks right) (fn [state] (assoc state :available true))))]
    (swap! tx-commits inc)
    result))

(defn run
  "Runs the simulation with:
     :philosophers - number of philosophers (and forks)
     :think-ms     - thinking time in milliseconds
     :eat-ms       - dining time in milliseconds
     :rounds       - number of meals per philosopher
     :timeout-ms   - limit for waiting for all philosophers"
  [config]
  (let [philosophers (get config :philosophers 5)
        think-ms (get config :think-ms 20)
        eat-ms (get config :eat-ms 20)
        rounds (get config :rounds 3)]
    (reset! tx-attempts 0)
    (reset! tx-commits 0)
    (let [forks (vec (repeatedly philosophers
                                 (fn [] (ref {:available true, :uses 0}))))
          workers (vec (map (fn [index]
                              (future
                                (loop [left index
                                       right (mod (inc index) philosophers)
                                       remaining rounds]
                                  (when (pos? remaining)
                                    (Thread/sleep think-ms)
                                    (if (take-forks forks left right)
                                      (do
                                        (Thread/sleep eat-ms)
                                        (release-forks forks left right)
                                        (recur left right (dec remaining)))
                                      (recur left right remaining))))))
                            (range philosophers)))
          started (System/nanoTime)]
      (let [timeout-ms (get config :timeout-ms
                            (* 2000 (+ 1 rounds) (+ think-ms eat-ms)))
            outcomes (mapv (fn [worker] (deref worker timeout-ms :timeout))
                           workers)
            elapsed-ms (quot (- (System/nanoTime) started) 1000000)
            attempts (deref tx-attempts)
            commits (deref tx-commits)]
        {:philosophers philosophers
         :elapsed-ms elapsed-ms
         :transaction-attempts attempts
         :transaction-commits commits
         :transaction-restarts (- attempts commits)
         :fork-uses (mapv (fn [fork] (get (deref fork) :uses)) forks)
         :timed-out (count (filter (fn [outcome] (= outcome :timeout)) outcomes))}))))

