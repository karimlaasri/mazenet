package de.fhac.mazenet.client;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.Scanner;
import java.util.concurrent.ExecutionException;

import javax.xml.bind.UnmarshalException;

import de.fhac.mazenet.server.game.Board;
import de.fhac.mazenet.server.game.Card;
import de.fhac.mazenet.server.game.Game;
import de.fhac.mazenet.server.game.Player;
import de.fhac.mazenet.server.game.Position;
import de.fhac.mazenet.server.generated.AcceptMessageData;
import de.fhac.mazenet.server.generated.AwaitMoveMessageData;
import de.fhac.mazenet.server.generated.BoardData;
import de.fhac.mazenet.server.generated.CardData;
import de.fhac.mazenet.server.generated.ClientRole;
import de.fhac.mazenet.server.generated.LoginMessageData;
import de.fhac.mazenet.server.generated.MazeCom;
import de.fhac.mazenet.server.generated.MazeComMessagetype;
import de.fhac.mazenet.server.generated.MoveMessageData;
import de.fhac.mazenet.server.generated.ObjectFactory;
import de.fhac.mazenet.server.generated.PositionData;
import de.fhac.mazenet.server.generated.Treasure;
import de.fhac.mazenet.server.generated.TreasuresToGoData;
import de.fhac.mazenet.server.networking.Connection;
import de.fhac.mazenet.server.networking.MazeComMessageFactory;
import de.fhac.mazenet.server.networking.XmlInputStream;
import de.fhac.mazenet.server.networking.XmlOutputStream;

public class Client {
	private static Socket socket;
	private static Game game;
	private static FileInputStream configuration_file;
	private static Connection connection;
	private static ObjectFactory objectFactory;
	private static Board board;
	private static Properties props;
	private static boolean isGameOn = true;

	public static void main(String[] args)
			throws UnknownHostException, IOException, InterruptedException, ExecutionException, UnmarshalException {

		// Konfiguration des Spiels

		game = new Game();
		objectFactory = new ObjectFactory();
		props = new Properties();

		// Die Config Datei einlesen

		configuration_file = new FileInputStream("src/main/resources/config-file.properties");
		props.load(configuration_file);

		// Die Properties innerhalb der Config Datei einlesen

		String host = props.getProperty("host");
		String player = props.getProperty("username");
		int port = Integer.parseInt(props.getProperty("port"));

		// Die Verbindung einstellen

		socket = new Socket(host, port);
		connection = new Connection(socket, game);

		// Login Message senden

		MazeCom loginMessageData = MazeComMessageFactory.createLoginMessage(player);
		connection.sendMessage(loginMessageData);

		// Die Antwort sowie der ID des LoginMessage erhalten

		MazeCom loginReplyMessage = connection.receiveMessage();
		int id = loginReplyMessage.getLoginReplyMessage().getNewID();

		// Der Spieler wartet, bis er spielen muss

		MazeCom awaitMessage = connection.receiveMessage();
		PositionData shiftPosition = objectFactory.createPositionData();
		while (isGameOn) {

			// Der Typ des MazeComMessage erhalten

			MazeComMessagetype messageType = awaitMessage.getMessagetype();

			switch (messageType) {

			// Wenn der Spieler, spielen muss

			case AWAITMOVE:

				// Die Liste aller Schätze erhalten

				List<TreasuresToGoData> treasures = awaitMessage.getAwaitMoveMessage().getTreasuresToGo();

				// Das aktuelle Schatz erhalten

				Treasure treasureToFind = awaitMessage.getAwaitMoveMessage().getTreasureToFindNext();

				// Den aktuellen Zustand des Board erhalten

				BoardData boardData = awaitMessage.getAwaitMoveMessage().getBoard();
				board = new Board(boardData);

				// Die Position des gesuchten Schatzes sowie die Position des Spielers erhalten

				PositionData treasurePosition = board.findTreasure(treasureToFind);
				PositionData playerPosition = board.findPlayer(id);

				// Ein Objekt vom Typ MazeCom erzeugen, damit der Spieler sein Move senden kann

				MazeCom move = objectFactory.createMazeCom();
				

				// Die aktuelle shiftCard des Boards erhalten

				CardData shiftCardData = awaitMessage.getAwaitMoveMessage().getBoard().getShiftCard();
				Card shiftCard = new Card(shiftCardData);

				// Damit man weiss, ob eine SchiebPosition + ein PossiblePath gefunden wurde
				boolean found = false;

				// Wenn der Schatz auf der Schiebkarte steht
				if (treasurePosition == null) {

					// Die möglichen ShiftPositionen erhalten
					List<Position> possibleShiftPositions = Position.getPossiblePositionsForShiftcard();

					// Das Reinschieben der Karte an einer zufälligen Position und die Nachricht
					// senden
					possibleShiftPositions.remove(new Position(shiftPosition).getOpposite());
					sendMove(shiftCard,
							possibleShiftPositions.get((int) Math.random() * (possibleShiftPositions.size())),
							new Position(playerPosition), id);

					MazeCom acceptMessageData = connection.receiveMessage();

					MazeCom moveInfoMessage = connection.receiveMessage();

					awaitMessage = connection.receiveMessage();

					// Die neue Liste der Schätze erhalten

					treasures = awaitMessage.getAwaitMoveMessage().getTreasuresToGo();

					continue;
				}
				// Hier versucht man alle möglichkeiten des Reinschiebens der Karte, wenn ein
				// Weg zum Schatz
				// möglich ist, geht man zur Position
				List<Position> shiftablePos = Position.getPossiblePositionsForShiftcard();
				shiftablePos.remove(new Position(shiftPosition).getOpposite());
				for (Position position : shiftablePos) {

					// Versuchen, ob die aktuelle Position in der Liste ein shiftablePosition ist

					if (position.isLooseShiftPosition()) {

						// Wenn Ja, die MoveMessageData erzeugen

						MoveMessageData fakeMoveMessage = objectFactory.createMoveMessageData();
						fakeMoveMessage.setShiftCard(shiftCard);
						fakeMoveMessage.setShiftPosition(position);

						// ein Fake Board erzeugen

						Board fakeBoard = board.fakeShift(fakeMoveMessage);
						PositionData fakePlayer = fakeBoard.findPlayer(id);
						PositionData fakeTreasure = fakeBoard.findTreasure(treasureToFind);

						// Wenn ein Weg zum Schatz moglich ist

						if (fakeBoard.pathPossible(fakePlayer, fakeTreasure)) {
							shiftPosition = position;
							treasurePosition = fakeTreasure;
							found = true;
							break;
						}
					}
				}

				// Wenn keinen Weg gefunden wurde
				if (found == false) {

					// hier versucht man zur Position, die dem Schatz am nächsten liegt, zu gehen
					Position posToGo = getNearestPositionToTreasure(new Position(playerPosition),
							new Position(treasurePosition));

					// Dann versucht man, wo die Karte reingeschoben würde, um zur vorherigen
					// Position gehen zu können
					List<Position> shiftablePositions = Position.getPossiblePositionsForShiftcard();
					shiftablePositions.remove(new Position(shiftPosition).getOpposite());
					
					System.out.println("SHIFT POSITION : "+ shiftPosition.toString() + " Opposite : "+ new Position(shiftPosition).getOpposite() );
					Collections.shuffle(shiftablePositions);
					for (Position position : shiftablePositions) {
						if (position.isLooseShiftPosition()) {
							MoveMessageData fakeMoveMessage = objectFactory.createMoveMessageData();
							fakeMoveMessage.setShiftCard(shiftCard);
							fakeMoveMessage.setShiftPosition(position);
							
							Board fakeBoard = board.fakeShift(fakeMoveMessage);
							PositionData fakePlayer = fakeBoard.findPlayer(id);
							if (fakeBoard.pathPossible(fakePlayer, posToGo)) {
								shiftPosition = position;
								found = true;
								break;
							}
						}
					}

					sendMove(shiftCard, new Position(shiftPosition), posToGo, id);

					MazeCom acceptMessageData = connection.receiveMessage();

					MazeCom moveInfoMessage = connection.receiveMessage();

					awaitMessage = connection.receiveMessage();

					treasures = awaitMessage.getAwaitMoveMessage().getTreasuresToGo();
				}

				// Wenn einen Weg gefunden wurde, die Nachricht mit der ShiftPosition und
				// PinPosition
				// wird geschickt

				else {

					sendMove(shiftCard, new Position(shiftPosition), new Position(treasurePosition), id);

					MazeCom acceptMessageData = connection.receiveMessage();

					MazeCom moveInfoMessage = connection.receiveMessage();

					awaitMessage = connection.receiveMessage();

					treasures = awaitMessage.getAwaitMoveMessage().getTreasuresToGo();
				}
				break;

			case DISCONNECT:
				isGameOn = false;
				socket.close();
				break;

			case WIN:
				isGameOn = false;
				socket.close();
				break;
			}

		}
		socket.close();
	}

	public static void sendMove(Card shiftCard, Position shiftPosition, Position newPinPos, int id) {

		MazeCom move = objectFactory.createMazeCom();

		move.setMessagetype(MazeComMessagetype.MOVE);
		move.setId(id);

		MoveMessageData moveMessageData = objectFactory.createMoveMessageData();
		moveMessageData.setShiftPosition(shiftPosition);
		moveMessageData.setShiftCard(shiftCard);
		moveMessageData.setNewPinPos(newPinPos);

		move.setMoveMessage(moveMessageData);

		connection.sendMessage(move);
	}

	public static Position getNearestPositionToTreasure(Position playerPosition, Position treasurePosition) {
		List<Position> reachablePositions = board.getAllReachablePositions(playerPosition);
		int distance = 12;
		Position posToGo = new Position();
		reachablePositions.remove(playerPosition);
		for (Position reachablePos : reachablePositions) {
			if (distance > Math.abs(reachablePos.getCol() - treasurePosition.getCol())
					+ Math.abs(reachablePos.getRow() - treasurePosition.getRow())) {
				distance = Math.abs(reachablePos.getCol() - treasurePosition.getCol())
						+ Math.abs(reachablePos.getRow() - treasurePosition.getRow());
				posToGo = reachablePos;
			}
		}
		return posToGo;
	}

}