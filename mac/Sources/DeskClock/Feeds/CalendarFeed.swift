import EventKit
import Foundation

/// Ближайшая встреча и напоминания на сегодня — из Календаря и Напоминаний macOS
/// (туда же приходят Google-календари, если аккаунт добавлен в настройках).
@MainActor
final class CalendarFeed {
    struct Item {
        let title: String?
        let start: Date
        let end: Date
        let isAllDay: Bool
    }

    private static let refreshInterval: TimeInterval = 60
    private static let lookAhead: TimeInterval = 24 * 3600

    var onChange: ((CalendarEvent?, Int?) -> Void)?

    private let store = EKEventStore()
    private var timer: Timer?
    private var canReadEvents = false
    private var canReadReminders = false

    func start() {
        Task { @MainActor in
            canReadEvents = (try? await store.requestFullAccessToEvents()) ?? false
            canReadReminders = (try? await store.requestFullAccessToReminders()) ?? false
            refresh()
        }
        NotificationCenter.default.addObserver(forName: .EKEventStoreChanged, object: store, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.refresh() }
        }
        timer = Timer.scheduledTimer(withTimeInterval: Self.refreshInterval, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.refresh() }
        }
    }

    func refresh() {
        let now = Date.now
        let event: CalendarEvent? = canReadEvents ? Self.next(of: upcoming(from: now), now: now) : nil
        guard canReadReminders else {
            onChange?(event, nil)
            return
        }

        let endOfToday = Calendar.current.date(byAdding: .day, value: 1, to: Calendar.current.startOfDay(for: now)) ?? now
        let predicate = store.predicateForIncompleteReminders(withDueDateStarting: nil, ending: endOfToday, calendars: nil)
        store.fetchReminders(matching: predicate) { [weak self] reminders in
            let count = reminders?.count
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.onChange?(event, count) }
            }
        }
    }

    private func upcoming(from now: Date) -> [Item] {
        let predicate = store.predicateForEvents(withStart: now, end: now.addingTimeInterval(Self.lookAhead), calendars: nil)
        return store.events(matching: predicate).map {
            Item(title: $0.title, start: $0.startDate, end: $0.endDate, isAllDay: $0.isAllDay)
        }
    }

    /// Ближайшая не на весь день и ещё не закончившаяся. Идущая сейчас тоже считается.
    static func next(of items: [Item], now: Date) -> CalendarEvent? {
        items
            .filter { !$0.isAllDay && $0.end > now }
            .min { $0.start < $1.start }
            .map { item in
                let title = item.title?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                return CalendarEvent(title: title.isEmpty ? "Без названия" : title, start: item.start, end: item.end)
            }
    }
}
