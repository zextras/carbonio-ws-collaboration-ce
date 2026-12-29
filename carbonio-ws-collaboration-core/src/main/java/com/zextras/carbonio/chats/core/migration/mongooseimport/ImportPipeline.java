// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.migration.mongooseimport;

import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import com.zextras.carbonio.chats.core.migration.MigrationProgress;
import com.zextras.carbonio.chats.core.migration.mongooseimport.TargetRooms.TargetRoom;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

// The reader thread owns the source connection, the calling thread owns the migration connection.
final class ImportPipeline {

  sealed interface Item permits Start, Entry, End, Done, Failed {
    default int weight() {
      return 0;
    }
  }

  record Start(
      TargetRoom room,
      long floor,
      List<PinImporter.Pin> pins,
      Map<String, MarkerTranscriber.Marker> markers)
      implements Item {}

  record Entry(long mam, String server, String user, ParsedRow parsed, int weight)
      implements Item {}

  record End() implements Item {}

  record Done() implements Item {}

  record Failed(Throwable cause) implements Item {}

  interface Source {
    void read(TargetRoom room, RoomReader.Sink sink) throws SQLException, InterruptedException;

    long currentMam();
  }

  interface Target {
    void beginRoom(
        TargetRoom room,
        long floor,
        List<PinImporter.Pin> pins,
        Map<String, MarkerTranscriber.Marker> markers)
        throws SQLException;

    void handle(long mam, String server, String user, ParsedRow parsed) throws SQLException;

    void endRoom() throws SQLException;

    String currentRoomId();

    long failedMam();

    default void discardRow(long mam) {}

    default long written() {
      return 0;
    }
  }

  private static final int BUDGET_KIB = 16 * 1024;
  private static final long POLL_MILLIS = 1_000;
  private static final long JOIN_SECONDS = 60;
  private static final long PROGRESS_NANOS = TimeUnit.SECONDS.toNanos(60);
  private static final long STATUS_NANOS = TimeUnit.SECONDS.toNanos(5);

  private final BlockingQueue<Item> queue = new LinkedBlockingQueue<>();
  private final Semaphore budget;
  private final int budgetKib;
  private final long pollMillis;
  private final ImportContext context;
  private volatile boolean stopped;

  private ImportPipeline(int budgetKib, long pollMillis, ImportContext context) {
    this.budget = new Semaphore(budgetKib);
    this.budgetKib = budgetKib;
    this.pollMillis = pollMillis;
    this.context = context;
  }

  static void run(List<TargetRoom> rooms, Source reader, Target importer, ImportContext context) {
    run(rooms, reader, importer, context, BUDGET_KIB);
  }

  static void run(
      List<TargetRoom> rooms,
      Source reader,
      Target importer,
      ImportContext context,
      int budgetKib) {
    run(rooms, reader, importer, context, budgetKib, POLL_MILLIS);
  }

  static void run(
      List<TargetRoom> rooms,
      Source reader,
      Target importer,
      ImportContext context,
      int budgetKib,
      long pollMillis) {
    new ImportPipeline(budgetKib, pollMillis, context).execute(rooms, reader, importer);
  }

  private void execute(List<TargetRoom> rooms, Source reader, Target importer) {
    Thread thread = new Thread(() -> produce(rooms, reader), "mongoose-import-reader");
    thread.setDaemon(true);
    thread.start();
    try {
      consume(importer, thread, rooms.size());
    } catch (Error error) {
      throw new IllegalStateException(
          "MongooseIM import failed (" + error.getClass().getSimpleName() + ")", error);
    } finally {
      stopped = true;
      thread.interrupt();
      try {
        thread.join(TimeUnit.SECONDS.toMillis(JOIN_SECONDS));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private void produce(List<TargetRoom> rooms, Source reader) {
    String roomId = null;
    try {
      for (TargetRoom room : rooms) {
        roomId = room.id();
        reader.read(room, this::put);
      }
      queue.add(new Done());
    } catch (SQLException e) {
      queue.add(new Failed(failure(roomId, reader.currentMam(), e)));
    } catch (Throwable t) {
      queue.add(new Failed(t));
    }
  }

  private void put(Item item) throws InterruptedException {
    int weight = cost(item);
    while (weight > 0 && !budget.tryAcquire(weight, pollMillis, TimeUnit.MILLISECONDS)) {
      if (stopped) {
        throw new InterruptedException("import stopped");
      }
    }
    queue.add(item);
  }

  private void consume(Target importer, Thread reader, int totalRooms) {
    long started = System.nanoTime();
    long lastLog = started;
    long lastStatus = started;
    int roomsDone = 0;
    while (true) {
      Item item = next(reader);
      MigrationProgress.tick();
      budget.release(cost(item));
      try {
        switch (item) {
          case Start start ->
              importer.beginRoom(start.room(), start.floor(), start.pins(), start.markers());
          case Entry entry -> {
            context.rowRead();
            handleEntry(importer, entry);
          }
          case End end -> {
            importer.endRoom();
            roomsDone++;
          }
          case Done done -> {
            return;
          }
          case Failed failed -> throw rethrow(failed.cause());
        }
      } catch (SQLException e) {
        throw failure(importer.currentRoomId(), importer.failedMam(), e);
      }
      long now = System.nanoTime();
      if (now - lastStatus >= STATUS_NANOS) {
        lastStatus = now;
        MigrationProgress.tick(
            "Importing MongooseIM history: rooms="
                + roomsDone
                + "/"
                + totalRooms
                + " messages="
                + importer.written());
      }
      if (now - lastLog >= PROGRESS_NANOS) {
        lastLog = now;
        ChatsLogger.info(
            ImportPipeline.class,
            "MongooseIM import progress: rooms="
                + roomsDone
                + "/"
                + totalRooms
                + " rowsRead="
                + context.rowsRead()
                + " written="
                + importer.written()
                + " elapsedSec="
                + TimeUnit.NANOSECONDS.toSeconds(now - started));
      }
    }
  }

  private void handleEntry(Target importer, Entry entry) throws SQLException {
    try {
      importer.handle(entry.mam(), entry.server(), entry.user(), entry.parsed());
    } catch (RuntimeException e) {
      context.count(SkipReason.ROW_IMPORT_ERROR, importer.currentRoomId(), entry.mam());
      importer.discardRow(entry.mam());
    }
  }

  private Item next(Thread reader) {
    try {
      while (true) {
        Item item = queue.poll(pollMillis, TimeUnit.MILLISECONDS);
        if (item != null) {
          return item;
        }
        if (!reader.isAlive() && queue.isEmpty()) {
          throw new IllegalStateException("MongooseIM import failed: the source reader stopped");
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("MongooseIM import interrupted");
    }
  }

  private int cost(Item item) {
    return Math.min(item.weight(), budgetKib);
  }

  private static RuntimeException rethrow(Throwable cause) {
    if (cause instanceof Error error) {
      throw error;
    }
    if (cause instanceof RuntimeException runtime) {
      return runtime;
    }
    return new IllegalStateException("MongooseIM import failed in the source reader", cause);
  }

  private static IllegalStateException failure(String roomId, long mam, SQLException e) {
    return new IllegalStateException(
        "MongooseIM import failed (room "
            + roomId
            + ", mam "
            + mam
            + ", SQLState "
            + e.getSQLState()
            + ")");
  }
}
